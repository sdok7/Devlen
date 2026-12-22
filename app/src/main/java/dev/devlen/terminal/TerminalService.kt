package dev.devlen.terminal

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import dev.devlen.MainActivity
import dev.devlen.ProjectStorage
import dev.devlen.bootstrap.InstalledEnvironment
import java.io.File

internal class TerminalService : Service() {
    inner class LocalBinder : Binder() {
        fun getService(): TerminalService = this@TerminalService
    }

    private val binder = LocalBinder()
    private var client: ProotTerminalClient? = null
    private var sessionProjectPath: String? = null
    var sessionError: String? = null
        private set

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            val requestedPath = intent.getStringExtra(EXTRA_PROJECT_PATH)
            if (sessionProjectPath == null || requestedPath == null ||
                requestedPath == sessionProjectPath
            ) {
                stopSession()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            return START_NOT_STICKY
        }

        startForeground(NOTIFICATION_ID, createNotification())
        val requestedPath = intent?.getStringExtra(EXTRA_PROJECT_PATH)
        if (requestedPath == null) {
            sessionError = "No project was selected for the terminal."
            return START_NOT_STICKY
        }

        try {
            val projectDirectory = validateProjectDirectory(requestedPath)
            if (sessionProjectPath == projectDirectory.absolutePath &&
                session?.isRunning == true
            ) {
                return START_NOT_STICKY
            }

            stopSession()
            val environment = InstalledEnvironment.find(this)
                ?: throw IllegalStateException("Debian is not installed.")
            val newClient = ProotTerminalClient(this, environment, projectDirectory)
            client = newClient
            sessionProjectPath = projectDirectory.absolutePath
            sessionError = null
            session = newClient.createSession()
            updateNotification(projectDirectory.name)
        } catch (error: Exception) {
            stopSession()
            sessionError = error.message ?: "Could not start the terminal."
            updateNotification("Terminal unavailable")
        }

        return START_NOT_STICKY
    }

    private var session: com.termux.terminal.TerminalSession? = null

    fun currentSession(): com.termux.terminal.TerminalSession? = session

    fun currentClient(): ProotTerminalClient? = client

    override fun onDestroy() {
        stopSession()
        super.onDestroy()
    }

    private fun validateProjectDirectory(requestedPath: String): File {
        val projectDirectory = File(requestedPath).canonicalFile
        if (!ProjectStorage.isManagedProject(this, projectDirectory)) {
            throw IllegalArgumentException("The selected project folder is invalid.")
        }
        return projectDirectory
    }

    private fun stopSession() {
        if ((session?.pid ?: -1) > 0) session?.finishIfRunning()
        session = null
        client?.terminalView = null
        client = null
        sessionProjectPath = null
    }

    private fun createNotification(projectName: String = "Starting"): android.app.Notification {
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    NOTIFICATION_CHANNEL,
                    "Devlen terminal",
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
        }
        val stopIntent = Intent(this, TerminalService::class.java).setAction(ACTION_STOP)
        val stopPendingIntent = PendingIntent.getService(
            this,
            STOP_REQUEST_CODE,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val openIntent = Intent(this, MainActivity::class.java)
        val openPendingIntent = PendingIntent.getActivity(
            this,
            OPEN_REQUEST_CODE,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, NOTIFICATION_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .setContentTitle("Devlen terminal")
            .setContentText(if (projectName == "Starting") "Starting terminal…" else projectName)
            .setContentIntent(openPendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(android.R.drawable.ic_media_pause, "Stop", stopPendingIntent)
            .build()
    }

    private fun updateNotification(projectName: String) {
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, createNotification(projectName))
    }

    companion object {
        const val EXTRA_PROJECT_PATH = "dev.devlen.extra.PROJECT_PATH"
        private const val ACTION_STOP = "dev.devlen.action.STOP_TERMINAL"

        fun requestStop(context: android.content.Context, projectDirectory: File) {
            context.startService(
                Intent(context, TerminalService::class.java)
                    .setAction(ACTION_STOP)
                    .putExtra(EXTRA_PROJECT_PATH, projectDirectory.canonicalPath),
            )
        }

        private const val NOTIFICATION_CHANNEL = "terminal-service"
        private const val NOTIFICATION_ID = 102
        private const val STOP_REQUEST_CODE = 1
        private const val OPEN_REQUEST_CODE = 2
    }
}
