package com.lsi.netconfd

import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import java.io.File

class MainActivity : AppCompatActivity() {
    private external fun startAgent(modules: String, dir: String): Int
    private external fun stopAgent()
    private external fun agentStatus(): Int
    private lateinit var status: TextView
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
                state == 2 -> "Running · private socket only"
                state == 3 -> "Stopping…"
                failure != null -> failure
                state < 0 -> "Agent error $state"
                else -> "Stopped"
            }
            toggle.isEnabled = !preparing && state != 1 && state != 3
            toggle.text = if (state == 2) "Stop agent" else "Start agent"
            status.postDelayed(this, 250)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        status = TextView(this)
        toggle = Button(this)
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER
            addView(TextView(context).apply { text = "Yuma123 NETCONF"; textSize = 24f })
            addView(status)
            addView(toggle)
        })
        toggle.setOnClickListener {
            if (agentStatus() == 2) {
                stopAgent()
            } else if (!preparing && agentStatus() <= 0) {
                preparing = true
                toggle.isEnabled = false
                val dir = File(noBackupFilesDir, "ym")
                val modules = File(dir, "modules")
                Thread {
                    val error = runCatching { extract("modules", modules) }.exceptionOrNull()
                    runOnUiThread {
                        preparing = false
                        failure = error?.message
                        if (active && error == null) startAgent(modules.path, dir.path)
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
