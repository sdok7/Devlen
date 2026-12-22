package dev.devlen

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.HttpsURLConnection

internal data class GitHubUser(
    val id: Long,
    val login: String,
    val name: String?,
    val email: String?,
) {
    val gitName: String get() = name?.takeIf { it.isNotBlank() } ?: login
    val gitEmail: String get() = email?.takeIf { it.isNotBlank() }
        ?: "$id+$login@users.noreply.github.com"
}

internal data class GitHubRepository(
    val id: Long,
    val name: String,
    val fullName: String,
    val cloneUrl: String,
    val isPrivate: Boolean,
    val defaultBranch: String?,
)

internal data class GitHubDeviceFlow(
    val deviceCode: String,
    val userCode: String,
    val verificationUri: String,
    val completeUri: String?,
    val expiresInSeconds: Long,
    val intervalSeconds: Long,
)

internal sealed interface GitHubDevicePoll {
    data class Authorized(val accessToken: String) : GitHubDevicePoll
    data object Pending : GitHubDevicePoll
    data class SlowDown(val extraSeconds: Long) : GitHubDevicePoll
    data object Expired : GitHubDevicePoll
    data object Denied : GitHubDevicePoll
}

internal object GitHubTokenStore {
    private const val KEY_ALIAS = "devlen.github.oauth.token"
    private const val PREFERENCES = "github-account"
    private const val TOKEN_KEY = "encrypted-token"
    private const val ACCOUNT_KEY = "account"
    private const val IV_LENGTH = 12

    fun readToken(context: Context): String? {
        val encoded = preferences(context).getString(TOKEN_KEY, null) ?: return null
        try {
            val payload = Base64.decode(encoded, Base64.NO_WRAP)
            if (payload.size <= IV_LENGTH) throw GeneralSecurityException("Invalid token data.")
            val iv = payload.copyOfRange(0, IV_LENGTH)
            val ciphertext = payload.copyOfRange(IV_LENGTH, payload.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(create = false), GCMParameterSpec(128, iv))
            return String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8)
        } catch (failure: GeneralSecurityException) {
            throw IOException("Saved GitHub sign-in could not be decrypted. Sign in again.", failure)
        } catch (failure: IllegalArgumentException) {
            throw IOException("Saved GitHub sign-in is invalid. Sign in again.", failure)
        }
    }

    fun readAccount(context: Context): GitHubUser? {
        val json = preferences(context).getString(ACCOUNT_KEY, null) ?: return null
        return try {
            JSONObject(json).let {
                GitHubUser(
                    id = it.getLong("id"),
                    login = it.getString("login"),
                    name = it.optString("name").takeIf { value -> value.isNotBlank() },
                    email = it.optString("email").takeIf { value -> value.isNotBlank() },
                )
            }
        } catch (failure: org.json.JSONException) {
            throw IOException("Saved GitHub account details are invalid. Sign in again.", failure)
        }
    }

    fun save(context: Context, token: String, user: GitHubUser) {
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key(create = true))
            val ciphertext = cipher.doFinal(token.toByteArray(StandardCharsets.UTF_8))
            val payload = cipher.iv + ciphertext
            val account = JSONObject()
                .put("id", user.id)
                .put("login", user.login)
                .put("name", user.name)
                .put("email", user.email)
            val saved = preferences(context).edit()
                .putString(TOKEN_KEY, Base64.encodeToString(payload, Base64.NO_WRAP))
                .putString(ACCOUNT_KEY, account.toString())
                .commit()
            if (!saved) throw IOException("Could not save the encrypted GitHub sign-in.")
        } catch (failure: GeneralSecurityException) {
            throw IOException("Could not encrypt the GitHub sign-in.", failure)
        }
    }

    fun clear(context: Context) {
        if (!preferences(context).edit().remove(TOKEN_KEY).remove(ACCOUNT_KEY).commit()) {
            throw IOException("Could not remove the saved GitHub sign-in.")
        }
        try {
            val store = KeyStore.getInstance("AndroidKeyStore")
            store.load(null)
            if (store.containsAlias(KEY_ALIAS)) store.deleteEntry(KEY_ALIAS)
        } catch (failure: GeneralSecurityException) {
            throw IOException("Could not remove the GitHub encryption key.", failure)
        }
    }

    private fun key(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore")
        store.load(null)
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        if (!create) throw GeneralSecurityException("GitHub encryption key is missing.")

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return generator.generateKey()
    }

    private fun preferences(context: Context) =
        context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
}

internal object GitHubApi {
    private const val CLIENT_ID = "Ov23liRy9TOrq8zKlDqR"
    private const val DEVICE_CODE_URL = "https://github.com/login/device/code"
    private const val ACCESS_TOKEN_URL = "https://github.com/login/oauth/access_token"
    private const val API_URL = "https://api.github.com"
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 20_000

    fun requestDeviceFlow(): GitHubDeviceFlow {
        val json = postForm(
            DEVICE_CODE_URL,
            mapOf("client_id" to CLIENT_ID, "scope" to "repo read:user"),
        )
        return try {
            GitHubDeviceFlow(
                deviceCode = json.getString("device_code"),
                userCode = json.getString("user_code"),
                verificationUri = json.getString("verification_uri"),
                completeUri = json.optString("verification_uri_complete")
                    .takeIf { it.isNotBlank() },
                expiresInSeconds = json.getLong("expires_in"),
                intervalSeconds = json.optLong("interval", 5L),
            )
        } catch (failure: org.json.JSONException) {
            throw IOException("GitHub returned an invalid device sign-in response.", failure)
        }
    }

    fun pollDeviceFlow(flow: GitHubDeviceFlow): GitHubDevicePoll {
        val json = postForm(
            ACCESS_TOKEN_URL,
            mapOf(
                "client_id" to CLIENT_ID,
                "device_code" to flow.deviceCode,
                "grant_type" to "urn:ietf:params:oauth:grant-type:device_code",
            ),
        )
        return when (json.optString("error")) {
            "authorization_pending" -> GitHubDevicePoll.Pending
            "slow_down" -> GitHubDevicePoll.SlowDown(5L)
            "expired_token" -> GitHubDevicePoll.Expired
            "access_denied" -> GitHubDevicePoll.Denied
            "" -> json.optString("access_token").takeIf { it.isNotBlank() }
                ?.let { GitHubDevicePoll.Authorized(it) }
                ?: throw IOException("GitHub did not return an access token.")
            else -> throw IOException(
                json.optString("error_description").ifBlank {
                    "GitHub sign-in failed: ${json.optString("error")}."
                },
            )
        }
    }

    fun currentUser(token: String): GitHubUser {
        val json = requestJson("$API_URL/user", token)
        return try {
            GitHubUser(
                id = json.getLong("id"),
                login = json.getString("login"),
                name = json.optString("name").takeIf { it.isNotBlank() },
                email = json.optString("email").takeIf { it.isNotBlank() },
            )
        } catch (failure: org.json.JSONException) {
            throw IOException("GitHub returned invalid account details.", failure)
        }
    }

    fun repositories(token: String): List<GitHubRepository> {
        val json = requestArray("$API_URL/user/repos?sort=updated&per_page=100", token)
        return try {
            (0 until json.length()).map { index ->
                val repository = json.getJSONObject(index)
                GitHubRepository(
                    id = repository.getLong("id"),
                    name = repository.getString("name"),
                    fullName = repository.getString("full_name"),
                    cloneUrl = repository.getString("clone_url"),
                    isPrivate = repository.optBoolean("private"),
                    defaultBranch = repository.optString("default_branch")
                        .takeIf { it.isNotBlank() },
                )
            }
        } catch (failure: org.json.JSONException) {
            throw IOException("GitHub returned an invalid repository list.", failure)
        }
    }

    private fun postForm(url: String, fields: Map<String, String>): JSONObject {
        val body = fields.entries.joinToString("&") { (key, value) ->
            "${formEncode(key)}=${formEncode(value)}"
        }.toByteArray(StandardCharsets.UTF_8)
        val connection = open(url).apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            setFixedLengthStreamingMode(body.size)
        }
        return try {
            connection.outputStream.use { it.write(body) }
            parseObject(connection)
        } finally {
            connection.disconnect()
        }
    }

    private fun requestJson(url: String, token: String): JSONObject {
        val connection = open(url).apply {
            setRequestProperty("Authorization", "Bearer $token")
        }
        return try {
            parseObject(connection)
        } finally {
            connection.disconnect()
        }
    }

    private fun requestArray(url: String, token: String): JSONArray {
        val connection = open(url).apply {
            setRequestProperty("Authorization", "Bearer $token")
        }
        return try {
            val text = readResponse(connection)
            try {
                JSONArray(text)
            } catch (failure: org.json.JSONException) {
                throw IOException("GitHub returned an invalid repository list.", failure)
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun open(url: String): HttpsURLConnection =
        (URL(url).openConnection() as HttpsURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            setRequestProperty("User-Agent", "Devlen-Android")
        }

    private fun parseObject(connection: HttpsURLConnection): JSONObject {
        val text = readResponse(connection)
        return try {
            JSONObject(text)
        } catch (failure: org.json.JSONException) {
            throw IOException("GitHub returned an invalid response.", failure)
        }
    }

    private fun readResponse(connection: HttpsURLConnection): String {
        val status = connection.responseCode
        val stream = if (status in 200..299) connection.inputStream else connection.errorStream
        val body = stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
        if (status !in 200..299) {
            if (status == 401) throw IOException("GitHub sign-in expired. Sign in again.")
            val detail = try {
                JSONObject(body).optString("message")
            } catch (_: org.json.JSONException) {
                ""
            }
            throw IOException(detail.ifBlank { "GitHub request failed with HTTP $status." })
        }
        return body
    }

    private fun formEncode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name())
}
