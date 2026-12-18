package com.lsi.netconfd

import android.os.Bundle
import android.widget.EditText
import android.widget.ScrollView
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import android.widget.CheckBox
import android.view.View
import com.lsi.netconfd.NativeAgent.agentStatus
import com.lsi.netconfd.NativeAgent.agentPort
import com.lsi.netconfd.NativeAgent.hostFingerprint
import com.lsi.netconfd.NativeAgent.ipv4Interfaces

class MainActivity : AppCompatActivity() {
    private lateinit var cameras: LinearLayout
    private lateinit var allowCamera: Button
    private lateinit var rear: CheckBox
    private lateinit var front: CheckBox

    private fun selectedCameras() =
        (if (rear.isChecked) CameraBridge.REAR else 0) or
        (if (front.isChecked) CameraBridge.FRONT else 0)

    private fun saveCameras(mask: Int) {
        if (agentStatus() == 2 && !NetconfdService.setCameras(mask)) {
            refreshCameras()
            android.widget.Toast.makeText(this, R.string.camera_denied, android.widget.Toast.LENGTH_LONG).show()
            return
        }
        getPreferences(MODE_PRIVATE).edit().putInt("lenses", mask).apply()
    }

    private fun refreshCameras() {
        val allowed = checkSelfPermission(android.Manifest.permission.CAMERA) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        allowCamera.visibility = if (allowed) View.GONE else View.VISIBLE
        val hasRear = CameraBridge.available(this, CameraBridge.REAR)
        val hasFront = CameraBridge.available(this, CameraBridge.FRONT)
        NativeAgent.cameraInventory((if (hasRear) CameraBridge.REAR else 0) or
            (if (hasFront) CameraBridge.FRONT else 0))
        rear.isEnabled = allowed && hasRear
        front.isEnabled = allowed && hasFront
        val saved = NetconfdService.request?.lenses ?: getPreferences(MODE_PRIVATE).getInt("lenses", 0)
        rear.isChecked = rear.isEnabled && saved and CameraBridge.REAR != 0
        front.isChecked = front.isEnabled && saved and CameraBridge.FRONT != 0
    }

    private lateinit var idle: EditText
    private lateinit var background: CheckBox
    private lateinit var wake: CheckBox
    private lateinit var notifications: Button
    private lateinit var status: TextView
    private lateinit var key: EditText
    private lateinit var password: EditText
    private lateinit var port: EditText
    private lateinit var toggle: Button
    private var interfaces = ""
    private var refreshAfter = 0L
    private var scanning = false
    private var active = false
    private var failure: String? = null

    private fun invalid(field: EditText, message: String) {
        failure = message
        status.text = message
        field.requestFocus()
        field.error = message
    }

    private fun refreshInterfaces(state: Int) {
        if (state != 2) {
            interfaces = ""
            refreshAfter = 0L
            return
        }
        val now = android.os.SystemClock.elapsedRealtime()
        if (scanning || now < refreshAfter) return
        scanning = true
        refreshAfter = now + 3000
        Thread {
            val snapshot = ipv4Interfaces()?.ifEmpty { "No active IPv4 addresses" }
                ?: "IPv4 addresses unavailable"
            runOnUiThread {
                scanning = false
                if (active && agentStatus() == 2) interfaces = snapshot
            }
        }.start()
    }

    private val update = object : Runnable {
        override fun run() {
            val state = agentStatus()
            val config = NetconfdService.request
            val preparing = config != null && state <= 0
            refreshInterfaces(state)
            cameras.visibility = if (preparing || state == 1 || state == 3) View.GONE else View.VISIBLE
            val message = when {
                preparing -> "Preparing YANG modules…"
                state == 1 -> "Starting…"
                state == 2 -> "Listening on all IPv4 interfaces\nnetconf · TCP ${agentPort()}\n${config?.methods.orEmpty()}\n\n${interfaces.ifEmpty { "Checking addresses…" }}\n\nHost key\n${hostFingerprint()}"
                state == 3 -> "Stopping…"
                failure != null -> failure
                NetconfdService.failure != null -> NetconfdService.failure
                state == -8 -> "Enter a password or a public key"
                state == -4 -> "Enter one ssh-ed25519 or ssh-rsa public key"
                state == -7 -> "Use an RSA key of at least 2048 bits"
                state == -5 -> "Cannot load host key"
                state == -6 -> "Cannot bind port"
                state < 0 -> "Agent error $state"
                key.text.isBlank() && password.text.isEmpty() -> "Enter a password or a public key to start."
                else -> "Stopped"
            }
            if (status.text.toString() != message) status.text = message
            key.isEnabled = !preparing && state <= 0
            password.isEnabled = key.isEnabled
            port.isEnabled = key.isEnabled
            idle.isEnabled = key.isEnabled
            background.isEnabled = key.isEnabled
            wake.isEnabled = key.isEnabled && background.isChecked
            toggle.isEnabled = !preparing && state != 1 && state != 3
            toggle.text = if (state == 2) "Stop agent" else "Start agent"
            status.postDelayed(this, 250)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getPreferences(MODE_PRIVATE)
        val config = NetconfdService.request
        status = TextView(this).apply { setTextIsSelectable(true) }
        key = EditText(this).apply {
            hint = "Paste id_ed25519.pub or id_rsa.pub"
            isSaveEnabled = false
            setText(config?.key ?: prefs.getString("publicKey", ""))
            maxLines = 5
        }
        password = EditText(this).apply {
            hint = "Password for this run only"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            isSaveEnabled = false
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO
            }
        }
        port = EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText(config?.port?.toString() ?: prefs.getString("port", "830"))
        }
        idle = EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText((config?.idle ?: prefs.getInt("idle", 3600)).toString())
            tag = "idle"
        }
        background = CheckBox(this).apply {
            text = "Keep running when locked or in the background"
            isChecked = config?.background ?: prefs.getBoolean("background", true)
            tag = "background"
        }
        wake = CheckBox(this).apply {
            text = "Keep CPU awake (uses more battery)"
            isChecked = config?.wake ?: prefs.getBoolean("wake", false)
            tag = "wake"
        }
        background.setOnCheckedChangeListener { _, checked ->
            if (!checked) wake.isChecked = false
        }
        notifications = Button(this).apply {
            text = "Allow notification with Stop action"
            setOnClickListener {
                if (android.os.Build.VERSION.SDK_INT >= 33) {
                    requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 830)
                }
            }
        }
        allowCamera = Button(this).apply {
            setText(R.string.allow_camera)
            setOnClickListener { requestPermissions(arrayOf(android.Manifest.permission.CAMERA), 831) }
        }
        rear = CheckBox(this).apply {
            setText(R.string.share_rear)
            tag = "rear"
            isSaveEnabled = false
        }
        front = CheckBox(this).apply {
            setText(R.string.share_front)
            tag = "front"
            isSaveEnabled = false
        }
        cameras = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(context).apply {
                setText(R.string.camera_notice)
            })
            addView(allowCamera)
            addView(rear)
            addView(front)
        }
        for (button in listOf(rear, front)) button.setOnClickListener {
            saveCameras(selectedCameras())
        }
        toggle = Button(this)
        key.tag = "publicKey"
        password.tag = "password"
        port.tag = "port"
        toggle.tag = "toggle"
        status.tag = "status"
        val form = LinearLayout(this).apply {
            val pad = (24 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
            orientation = LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER
            addView(TextView(context).apply { text = "netconfd-mobile"; textSize = 24f })
            addView(TextView(context).apply { text = "yuma123 2.15 · Lightside Instruments" })
            addView(TextView(context).apply { text = "SSH password for netconf" })
            addView(password)
            addView(TextView(context).apply { text = "Authorized public key (optional with password)" })
            addView(key)
            addView(TextView(context).apply { text = "SSH port (830 falls back to 10830)" })
            addView(port)
            addView(TextView(context).apply { text = "Idle timeout in seconds (0 disables it)" })
            addView(idle)
            addView(this@MainActivity.background)
            addView(wake)
            addView(notifications)
            addView(cameras)
            addView(status)
            addView(toggle)
        }
        setContentView(ScrollView(this).apply { addView(form) })
        toggle.setOnClickListener {
            if (agentStatus() == 2) {
                NetconfdService.stop()
            } else if (NetconfdService.request == null && agentStatus() <= 0) {
                val publicKey = key.text.toString().trim()
                val number = port.text.toString().toIntOrNull() ?: 0
                key.error = null
                password.error = null
                port.error = null
                if (publicKey.isEmpty() && password.text.isEmpty()) {
                    invalid(password, "Enter an SSH password or paste your public key.")
                    return@setOnClickListener
                }
                if (publicKey.isNotEmpty()) {
                    val supported = publicKey.startsWith("ssh-ed25519 ") || publicKey.startsWith("ssh-rsa ")
                    if (!supported || publicKey.contains('\n')) {
                        invalid(key, "Use one ssh-ed25519 or ssh-rsa public key, or leave blank for password login.")
                        return@setOnClickListener
                    }
                }
                if (number !in 1..65535) {
                    invalid(port, "Enter an SSH port from 1 to 65535.")
                    return@setOnClickListener
                }
                val seconds = idle.text.toString().toIntOrNull()
                if (seconds == null || (seconds != 0 && seconds !in 10..360000)) {
                    invalid(idle, "Enter 0 or 10–360000 seconds.")
                    return@setOnClickListener
                }
                failure = null
                val secret = password.text.toString().toByteArray(Charsets.UTF_8)
                password.text.clear()
                NetconfdService.start(this, AgentRequest(publicKey, secret, number, seconds,
                    background.isChecked, background.isChecked && wake.isChecked, selectedCameras()))
                status.removeCallbacks(update)
                update.run()
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>,
                                            grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 831) {
            refreshCameras()
            if (grantResults.firstOrNull() != android.content.pm.PackageManager.PERMISSION_GRANTED)
                android.widget.Toast.makeText(this, R.string.camera_denied, android.widget.Toast.LENGTH_LONG).show()
        }
    }

    override fun onResume() {
        super.onResume()
        refreshCameras()
        notifications.visibility = if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED) View.VISIBLE else View.GONE
    }

    override fun onStart() {
        super.onStart()
        active = true
        update.run()
    }

    override fun onStop() {
        active = false
        password.text.clear()
        status.removeCallbacks(update)
        if (!isChangingConfigurations && NetconfdService.request?.background == false) {
            NetconfdService.stop()
        }
        super.onStop()
    }
}
