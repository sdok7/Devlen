package dev.devlen.terminal

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inputmethod.InputMethodManager
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient
import dev.devlen.ProfileStorage
import dev.devlen.bootstrap.InstalledEnvironment
import java.io.File
import java.nio.charset.StandardCharsets

internal class ProotTerminalClient(
    context: Context,
    private val environment: InstalledEnvironment,
    projectDirectory: File,
    private val mode: TerminalSessionMode = TerminalSessionMode.TERMINAL,
) : TerminalSessionClient, TerminalViewClient {
    private val appContext = context.applicationContext
    private val prootTmp =
        File(appContext.cacheDir, "proot-tmp-${mode.name.lowercase()}").apply { mkdirs() }
    private val projectDirectory = projectDirectory.canonicalFile
    var terminalView: TerminalView? = null

    fun createSession(): TerminalSession {
        val prootPath = environment.proot.absolutePath
        val copilotHome = File(ProfileStorage.agentLoginsDirectory(appContext), "copilot")
        if (mode != TerminalSessionMode.TERMINAL) {
            check(copilotHome.isDirectory || copilotHome.mkdirs()) {
                "Could not prepare Copilot login storage."
            }
            val copilotMount = File(environment.rootfs, "root/.copilot")
            check(copilotMount.isDirectory || copilotMount.mkdirs()) {
                "Could not prepare the Copilot configuration directory."
            }
        }
        val workspace = File(environment.rootfs, "workspace")
        check(workspace.isDirectory || workspace.mkdirs()) {
            "Could not prepare the Debian workspace."
        }
        val args = mutableListOf(
            prootPath,
            "--kill-on-exit",
            "--link2symlink",
            "-0",
            "-r",
            environment.rootfs.absolutePath,
            "-b",
            "/dev",
            "-b",
            "/proc",
            "-b",
            "/sys",
            "-b",
            "${projectDirectory.absolutePath}:/workspace",
        )
        if (mode != TerminalSessionMode.TERMINAL) {
            args += listOf("-b", "${copilotHome.absolutePath}:/root/.copilot")
        }
        args += listOf(
            "-w",
            "/workspace",
            "/usr/bin/env",
            "-i",
            "HOME=/root",
            "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
            "TERM=xterm-256color",
            "LANG=C.UTF-8",
        )
        if (mode != TerminalSessionMode.TERMINAL) {
            args += listOf(
                "SSL_CERT_FILE=/etc/ssl/certs/ca-certificates.crt",
                "SSL_CERT_DIR=/etc/ssl/certs",
                "OPENSSL_CERT_FILE=/etc/ssl/certs/ca-certificates.crt",
                "CURL_CA_BUNDLE=/etc/ssl/certs/ca-certificates.crt",
                "REQUESTS_CA_BUNDLE=/etc/ssl/certs/ca-certificates.crt",
                "NODE_EXTRA_CA_CERTS=/etc/ssl/certs/ca-certificates.crt",
            )
        }
        when (mode) {
            TerminalSessionMode.TERMINAL -> args += listOf("/bin/bash", "--login")
            TerminalSessionMode.COPILOT_LOGIN -> args += listOf(
                "COPILOT_HOME=/root/.copilot",
                "/usr/local/bin/copilot",
                "login",
                "--device-code",
            )
            TerminalSessionMode.COPILOT -> args += listOf(
                "COPILOT_HOME=/root/.copilot",
                "/usr/local/bin/copilot",
            )
        }
        val env = arrayOf(
            "ANDROID_ROOT=/system",
            "ANDROID_DATA=/data",
            "HOME=${appContext.filesDir.absolutePath}",
            "LD_LIBRARY_PATH=${File(environment.prootPrefix, "lib").absolutePath}",
            "PROOT_LOADER=${environment.loader.absolutePath}",
            "PROOT_TMP_DIR=${prootTmp.absolutePath}",
            "TMPDIR=${prootTmp.absolutePath}",
            "PATH=${File(environment.prootPrefix, "bin").absolutePath}:/system/bin",
        )
        return TerminalSession(
            prootPath,
            appContext.filesDir.absolutePath,
            args.toTypedArray(),
            env,
            10_000,
            this,
        )
    }

    override fun onTextChanged(changedSession: TerminalSession) {
        terminalView?.post { terminalView?.onScreenUpdated() }
    }

    override fun onTitleChanged(changedSession: TerminalSession) = Unit

    override fun onSessionFinished(finishedSession: TerminalSession) = Unit

    override fun onCopyTextToClipboard(session: TerminalSession, text: String) {
        val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Terminal", text))
    }

    override fun onPasteTextFromClipboard(session: TerminalSession) {
        val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = clipboard.primaryClip?.getItemAt(0)?.coerceToText(appContext)?.toString() ?: return
        val bytes = text.toByteArray(StandardCharsets.UTF_8)
        session.write(bytes, 0, bytes.size)
    }

    override fun onBell(session: TerminalSession) = Unit

    override fun onColorsChanged(session: TerminalSession) {
        terminalView?.invalidate()
    }

    override fun onTerminalCursorStateChange(state: Boolean) {
        terminalView?.invalidate()
    }

    override fun getTerminalCursorStyle(): Int = 0

    override fun logError(tag: String, message: String) {
        Log.e(tag, message)
    }

    override fun logWarn(tag: String, message: String) {
        Log.w(tag, message)
    }

    override fun logInfo(tag: String, message: String) {
        Log.i(tag, message)
    }

    override fun logDebug(tag: String, message: String) {
        Log.d(tag, message)
    }

    override fun logVerbose(tag: String, message: String) {
        Log.v(tag, message)
    }

    override fun logStackTraceWithMessage(tag: String, message: String, e: Exception) {
        Log.e(tag, message, e)
    }

    override fun logStackTrace(tag: String, e: Exception) {
        Log.e(tag, e.message, e)
    }

    override fun onScale(scale: Float): Float = scale

    override fun onSingleTapUp(e: MotionEvent) {
        terminalView?.let { view ->
            view.requestFocus()
            val inputMethod =
                appContext.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            inputMethod.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    override fun shouldBackButtonBeMappedToEscape(): Boolean = false

    override fun shouldEnforceCharBasedInput(): Boolean = false

    override fun shouldUseCtrlSpaceWorkaround(): Boolean = false

    override fun isTerminalViewSelected(): Boolean = true

    override fun copyModeChanged(copyMode: Boolean) = Unit

    override fun onKeyDown(keyCode: Int, e: KeyEvent, session: TerminalSession): Boolean = false

    override fun onKeyUp(keyCode: Int, e: KeyEvent): Boolean = false

    override fun onLongPress(event: MotionEvent): Boolean = false

    override fun readControlKey(): Boolean = false

    override fun readAltKey(): Boolean = false

    override fun readShiftKey(): Boolean = false

    override fun readFnKey(): Boolean = false

    override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession): Boolean =
        false

    override fun onEmulatorSet() = Unit

    fun detachTerminalView(view: TerminalView) {
        if (terminalView === view) terminalView = null
    }
}
