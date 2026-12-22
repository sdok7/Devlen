package dev.devlen

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

internal data class SshServer(
    val id: String,
    val name: String,
    val host: String,
    val port: Int,
    val username: String,
    val privateKey: String,
    val keyPassphrase: String,
) {
    val endpoint: String get() = if (':' in host) "[$host]:$port" else "$host:$port"
}

internal data class ProjectDeploySettings(
    val serverId: String?,
    val command: String,
)

internal object DeployStorage {
    private const val KEY_ALIAS = "devlen.deploy.ssh.keys"
    private const val SERVER_PREFERENCES = "ssh-deploy-secrets"
    private const val SERVER_DATA_KEY = "encrypted-servers"
    private const val HOST_PREFERENCES = "ssh-known-hosts"
    private const val PROJECT_PREFERENCES = "project-deploy-settings"

    fun servers(context: Context): List<SshServer> {
        val encoded = serverPreferences(context).getString(SERVER_DATA_KEY, null) ?: return emptyList()
        val plaintext = try {
            AndroidKeyStoreCipher.decrypt(KEY_ALIAS, encoded)
        } catch (failure: IOException) {
            throw IOException("Saved SSH keys could not be decrypted.", failure)
        }
        return try {
            val array = JSONArray(plaintext)
            (0 until array.length()).map { index ->
                val json = array.getJSONObject(index)
                SshServer(
                    id = json.getString("id"),
                    name = json.getString("name"),
                    host = json.getString("host"),
                    port = json.getInt("port"),
                    username = json.getString("username"),
                    privateKey = json.getString("privateKey"),
                    keyPassphrase = json.optString("keyPassphrase"),
                )
            }
        } catch (failure: JSONException) {
            throw IOException("Saved SSH server details are invalid.", failure)
        }
    }

    fun saveServer(context: Context, server: SshServer) {
        val current = servers(context)
        val previous = current.firstOrNull { it.id == server.id }
        val updated = if (previous == null) {
            current + server
        } else {
            current.map { if (it.id == server.id) server else it }
        }
        saveServers(context, updated)
        if (
            previous != null &&
            (!previous.host.equals(server.host, ignoreCase = true) || previous.port != server.port)
        ) {
            forgetHostKey(context, previous)
        }
    }

    fun deleteServer(context: Context, id: String) {
        val current = servers(context)
        val removed = current.firstOrNull { it.id == id } ?: return
        saveServers(context, current.filterNot { it.id == id })
        forgetHostKey(context, removed)
    }

    fun projectSettings(context: Context, project: Project): ProjectDeploySettings {
        val preferences = projectPreferences(context)
        val path = project.directory.canonicalPath
        return ProjectDeploySettings(
            serverId = preferences.getString("server:$path", null),
            command = preferences.getString("command:$path", "").orEmpty(),
        )
    }

    fun saveProjectSettings(
        context: Context,
        project: Project,
        settings: ProjectDeploySettings,
    ) {
        val path = project.directory.canonicalPath
        if (!projectPreferences(context).edit()
                .putString("server:$path", settings.serverId)
                .putString("command:$path", settings.command)
                .commit()
        ) {
            throw IOException("Could not save this project's deploy settings.")
        }
    }

    fun knownHostKey(context: Context, server: SshServer): ByteArray? {
        val encoded = hostPreferences(context).getString(hostKeyPreference(server), null)
            ?: return null
        return try {
            Base64.decode(encoded, Base64.NO_WRAP)
        } catch (failure: IllegalArgumentException) {
            throw IOException("The saved SSH host key is invalid.", failure)
        }
    }

    fun rememberHostKey(context: Context, server: SshServer, key: ByteArray) {
        val saved = hostPreferences(context).edit()
            .putString(hostKeyPreference(server), Base64.encodeToString(key, Base64.NO_WRAP))
            .commit()
        if (!saved) throw IOException("Could not remember the SSH host key.")
    }

    fun forgetHostKey(context: Context, server: SshServer) {
        if (!hostPreferences(context).edit().remove(hostKeyPreference(server)).commit()) {
            throw IOException("Could not forget the SSH host key.")
        }
    }

    private fun saveServers(context: Context, servers: List<SshServer>) {
        val json = try {
            JSONArray().apply {
                servers.forEach { server ->
                    put(
                        JSONObject()
                            .put("id", server.id)
                            .put("name", server.name)
                            .put("host", server.host)
                            .put("port", server.port)
                            .put("username", server.username)
                            .put("privateKey", server.privateKey)
                            .put("keyPassphrase", server.keyPassphrase),
                    )
                }
            }.toString()
        } catch (failure: JSONException) {
            throw IOException("Could not encode SSH server details.", failure)
        }
        val encrypted = AndroidKeyStoreCipher.encrypt(KEY_ALIAS, json)
        if (!serverPreferences(context).edit().putString(SERVER_DATA_KEY, encrypted).commit()) {
            throw IOException("Could not save encrypted SSH server details.")
        }
    }

    private fun hostKeyPreference(server: SshServer): String =
        "host:${server.host.lowercase()}:${server.port}"

    private fun serverPreferences(context: Context) =
        context.applicationContext.getSharedPreferences(SERVER_PREFERENCES, Context.MODE_PRIVATE)

    private fun hostPreferences(context: Context) =
        context.applicationContext.getSharedPreferences(HOST_PREFERENCES, Context.MODE_PRIVATE)

    private fun projectPreferences(context: Context) =
        context.applicationContext.getSharedPreferences(PROJECT_PREFERENCES, Context.MODE_PRIVATE)
}
