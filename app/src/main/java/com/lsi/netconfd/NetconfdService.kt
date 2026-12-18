package com.lsi.netconfd

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.pm.PackageManager
import android.os.*
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.io.File
import java.util.concurrent.Executors

internal object NativeAgent {
    init { System.loadLibrary("netconfd") }
    external fun startAgent(modules: String, dir: String, key: String, port: Int,
                            password: ByteArray, idleTimeout: Int): Int
    external fun stopAgent()
    external fun cameraFocusRange(lens: Int, calibration: Int, minimum: Int)
    external fun cameraResolutions(lens: Int, sizes: String)
    external fun cameraInventory(lenses: Int)
    external fun shareCameras(lenses: Int)
    external fun agentStatus(): Int
    external fun agentPort(): Int
    external fun ipv4Interfaces(): String?
    external fun hostFingerprint(): String
}

internal class AgentRequest(val key: String, val password: ByteArray, val port: Int,
                            val idle: Int, val background: Boolean, val wake: Boolean,
                            var lenses: Int) {
    val methods = when {
        password.isEmpty() -> "Public key"
        key.isEmpty() -> "Password"
        else -> "Password or public key"
    }
}

class NetconfdService : Service() {
    companion object {
        private const val CHANNEL = "netconf"
        private const val ID = 830
        private const val STOP = "com.lsi.netconfd.STOP"
        private val files = Executors.newSingleThreadExecutor()

        // Main-thread only. Never put credentials in an Intent or restart the
        // listener from persisted credentials after process death.
        internal var request: AgentRequest? = null
            private set
        internal var failure: String? = null
            private set
        private var instance: NetconfdService? = null

        internal fun start(context: Context, config: AgentRequest) {
            if (request != null || NativeAgent.agentStatus() > 0) {
                config.password.fill(0)
                return
            }
            failure = null
            request = config
            try {
                ContextCompat.startForegroundService(context, Intent(context, NetconfdService::class.java))
            } catch (e: RuntimeException) {
                config.password.fill(0)
                request = null
                failure = "Android could not start the service. Try again with the app open."
            }
        }

        internal fun setCameras(lenses: Int): Boolean {
            val service = instance ?: return false
            val config = request ?: return false
            if (NativeAgent.agentStatus() != 2) return false
            if (lenses != 0 && !service.hasCameraPermission()) return false
            if (lenses == 0) CameraBridge.share(service.application, 0)
            try {
                service.foreground(lenses)
            } catch (e: SecurityException) {
                if (lenses == 0) stop()
                return false
            }
            config.lenses = lenses
            if (lenses != 0) CameraBridge.share(service.application, lenses)
            return true
        }

        internal fun stop() {
            request?.password?.fill(0)
            request = null
            instance?.shutdown()
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private var wakeLock: PowerManager.WakeLock? = null
    private var runningPort = 0

    override fun onBind(intent: Intent?) = null

    private fun notification(message: String): Notification {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), flags)
        val stop = PendingIntent.getService(this, 1,
            Intent(this, NetconfdService::class.java).setAction(STOP), flags)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle("netconfd-mobile")
            .setContentText(message)
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop agent", stop)
            .build()
    }

    private fun hasCameraPermission() =
        checkSelfPermission(android.Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    // Request camera privileges only from a visible activity with camera access.
    private fun serviceNotification(lenses: Int): Notification {
        val label = when (lenses) {
            CameraBridge.REAR -> "Rear camera"
            CameraBridge.FRONT -> "Front camera"
            CameraBridge.REAR or CameraBridge.FRONT -> "Rear and front cameras"
            else -> "NETCONF over SSH"
        }
        val details = if (runningPort == 0) "Starting SSH server…" else "TCP $runningPort"
        return notification("$label · $details")
    }

    private fun foreground(lenses: Int) {
        val notice = serviceNotification(lenses)
        if (Build.VERSION.SDK_INT >= 29) {
            var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            if (Build.VERSION.SDK_INT >= 30 && lenses != 0)
                types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            startForeground(ID, notice, types)
        } else {
            startForeground(ID, notice)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            stop()
            stopSelf()
            return START_NOT_STICKY
        }
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "NETCONF server", NotificationManager.IMPORTANCE_LOW))
        }
        instance = this
        val config = request
        if (!hasCameraPermission()) config?.lenses = 0
        try {
            foreground(config?.lenses ?: 0)
        } catch (e: SecurityException) {
            failure = "Android denied foreground camera access. Check app permissions and restart."
            stop()
            return START_NOT_STICKY
        }
        if (config == null) {
            shutdown()
            return START_NOT_STICKY
        }
        if (config.wake) {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "netconfd:agent").apply { acquire() }
        }
        val dir = File(noBackupFilesDir, "ym")
        val modules = File(dir, "modules")
        files.execute {
            val error = runCatching { extract("modules", modules) }.exceptionOrNull()
            main.post {
                if (request !== config || instance !== this) return@post
                if (error != null) {
                    failure = "Cannot prepare YANG modules: ${error.message}"
                    stop()
                    return@post
                }
                val result = try {
                    NativeAgent.startAgent(modules.path, dir.path, config.key, config.port,
                        config.password, config.idle)
                } finally {
                    config.password.fill(0)
                }
                if (result != 0) {
                    stop()
                } else {
                    monitor.run()
                }
            }
        }
        return START_NOT_STICKY
    }

    private val monitor = object : Runnable {
        override fun run() {
            val config = request ?: return
            val state = NativeAgent.agentStatus()
            if (state <= 0) {
                stop()
                return
            }
            if (state == 2 && runningPort == 0) {
                runningPort = NativeAgent.agentPort()
                CameraBridge.share(application, config.lenses)
                if (Build.VERSION.SDK_INT < 33 || checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED) {
                    getSystemService(NotificationManager::class.java).notify(ID, serviceNotification(config.lenses))
                }
                getSharedPreferences("MainActivity", MODE_PRIVATE).edit()
                    .putString("publicKey", config.key).putString("port", config.port.toString())
                    .putInt("idle", config.idle).putBoolean("background", config.background)
                    .putBoolean("wake", config.wake).apply()
            }
            main.postDelayed(this, 250)
        }
    }

    private fun extract(name: String, dest: File) {
        if (name.endsWith(".LICENSE")) return
        if (name.endsWith(".yang")) {
            assets.open(name).use { input -> dest.outputStream().use { input.copyTo(it) } }
        } else {
            check(dest.isDirectory || dest.mkdirs())
            for (child in requireNotNull(assets.list(name))) extract("$name/$child", File(dest, child))
        }
    }

    private fun shutdown() {
        main.removeCallbacks(monitor)
        CameraBridge.share(application, 0)
        NativeAgent.stopAgent()
        wakeLock?.release()
        wakeLock = null
        runningPort = 0
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
            request?.password?.fill(0)
            request = null
            main.removeCallbacks(monitor)
            CameraBridge.share(application, 0)
            NativeAgent.stopAgent()
            wakeLock?.release()
            wakeLock = null
        }
        super.onDestroy()
    }
}
