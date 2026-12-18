package com.lsi.netconfd

import android.os.Bundle
import android.widget.EditText
import android.widget.ScrollView
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import java.io.File

class MainActivity : AppCompatActivity() {
    private external fun startAgent(modules: String, dir: String, key: String, port: Int): Int
    private external fun agentPort(): Int
    private external fun hostFingerprint(): String
    private external fun stopAgent()
    private external fun agentStatus(): Int
    private lateinit var status: TextView
    private lateinit var key: EditText
    private lateinit var port: EditText
    private lateinit var toggle: Button
    private var preparing = false
    private var active = false
    private var failure: String? = null

    private fun extract(name: String, dest: File) {
        if (name.endsWith(".yang")) {
            assets.open(name).use { input -> dest.outputStream().use { input.copyTo(it) } }
        } else {
            check(dest.isDirectory || dest.mkdirs())
            for (child in requireNotNull(assets.list(name))) extract("$name/$child", File(dest, child))
        }
    }

    private val update = object : Runnable {
        override fun run() {
            val state = agentStatus()
            status.text = when {
                preparing -> "Preparing YANG modules…"
                state == 1 -> "Starting…"
                state == 2 -> "Listening on all IPv4 interfaces\ninstrument · TCP ${agentPort()}\nHost key\n${hostFingerprint()}"
                state == 3 -> "Stopping…"
                failure != null -> failure
                state == -4 -> "Enter one ssh-ed25519 public key"
                state == -5 -> "Cannot load host key"
                state == -6 -> "Cannot bind port"
                state < 0 -> "Agent error $state"
                else -> "Stopped"
            }
            key.isEnabled = !preparing && state <= 0
            port.isEnabled = key.isEnabled
            toggle.isEnabled = !preparing && state != 1 && state != 3
            toggle.text = if (state == 2) "Stop agent" else "Start agent"
            status.postDelayed(this, 250)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getPreferences(MODE_PRIVATE)
        status = TextView(this).apply { setTextIsSelectable(true) }
        key = EditText(this).apply {
            hint = "ssh-ed25519 AAAA…"
            setText(prefs.getString("publicKey", ""))
            maxLines = 5
        }
        port = EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText(prefs.getString("port", "830"))
        }
        toggle = Button(this)
        val form = LinearLayout(this).apply {
            val pad = (24 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
            orientation = LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER
            addView(TextView(context).apply { text = "netconfd-mobile"; textSize = 24f })
            addView(TextView(context).apply { text = "yuma123 2.15 · Lightside Instruments" })
            addView(TextView(context).apply { text = "Authorized client public key" })
            addView(key)
            addView(TextView(context).apply { text = "SSH port (830 falls back to 10830)" })
            addView(port)
            addView(status)
            addView(toggle)
        }
        setContentView(ScrollView(this).apply { addView(form) })
        toggle.setOnClickListener {
            if (agentStatus() == 2) {
                stopAgent()
            } else if (!preparing && agentStatus() <= 0) {
                val publicKey = key.text.toString().trim()
                val number = port.text.toString().toIntOrNull() ?: 0
                if (!publicKey.startsWith("ssh-ed25519 ") || number !in 1..65535) {
                    failure = "Enter an Ed25519 public key and port 1–65535"
                    return@setOnClickListener
                }
                prefs.edit().putString("publicKey", publicKey).putString("port", number.toString()).apply()
                preparing = true
                key.isEnabled = false
                port.isEnabled = false
                toggle.isEnabled = false
                val dir = File(noBackupFilesDir, "ym")
                val modules = File(dir, "modules")
                Thread {
                    val error = runCatching { extract("modules", modules) }.exceptionOrNull()
                    runOnUiThread {
                        preparing = false
                        failure = error?.message
                        if (active && error == null) startAgent(modules.path, dir.path, publicKey, number)
                    }
                }.start()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        active = true
        update.run()
    }

    override fun onStop() {
        active = false
        status.removeCallbacks(update)
        stopAgent()
        super.onStop()
    }

    companion object {
        init { System.loadLibrary("netconfd") }
    }
}
