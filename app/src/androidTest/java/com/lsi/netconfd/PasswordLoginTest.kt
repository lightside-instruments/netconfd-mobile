package com.lsi.netconfd

import android.content.Context
import android.os.SystemClock
import android.widget.Button
import android.widget.CheckBox
import androidx.lifecycle.Lifecycle
import java.io.File
import android.widget.EditText
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.net.Socket
import java.net.NetworkInterface
import java.net.Inet4Address
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class PasswordLoginTest {
    @Test fun emptyKeyAllowsPasswordOnlyStartup() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("MainActivity", Context.MODE_PRIVATE)
        val saved = prefs.all
        // Never inherit the user's camera selection in authentication tests.
        prefs.edit().remove("lenses").commit()
        // Optional external SSH test. Only a temporary public key crosses ADB.
        val testKey = InstrumentationRegistry.getArguments().getString("testEd25519")
        val done = File(context.cacheDir, "netconf-test-done")
        done.delete()
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity {
                    val root = it.window.decorView
                    val key = root.findViewWithTag<EditText>("publicKey")
                    val password = root.findViewWithTag<EditText>("password")
                    val toggle = root.findViewWithTag<Button>("toggle")
                    key.setText("")
                    root.findViewWithTag<EditText>("port").setText("11830")
                    password.setText("")
                    toggle.performClick()
                    assertNotNull(password.error)
                    root.findViewWithTag<CheckBox>("background").isChecked = true
                    root.findViewWithTag<CheckBox>("wake").isChecked = true
                    root.findViewWithTag<EditText>("idle").setText("0")
                    if (testKey == null) password.setText(UUID.randomUUID().toString())
                    else key.setText("ssh-ed25519 $testKey")
                    toggle.performClick()
                    assertNull(key.error)
                    assertNull(password.error)
                }
                val deadline = SystemClock.elapsedRealtime() + 15000
                var status = ""
                while (SystemClock.elapsedRealtime() < deadline) {
                    SystemClock.sleep(200)
                    scenario.onActivity {
                        status = it.window.decorView.findViewWithTag<TextView>("status").text.toString()
                    }
                    if (status.contains("127.0.0.1") || status.startsWith("Agent error")) break
                }
                val method = if (testKey == null) "Password" else "Public key"
                assertTrue(status, status.contains("netconf · TCP 11830\n$method\n"))
                val expected = NetworkInterface.getNetworkInterfaces().toList()
                    .filter { it.isUp }.flatMap { device ->
                        device.inetAddresses.toList().filterIsInstance<Inet4Address>()
                            .filterNot { it.isAnyLocalAddress }
                            .map { "${device.name}  ${it.hostAddress}" }
                    }
                assertTrue(expected.isNotEmpty())
                assertTrue("Missing active IPv4 interface", expected.all { status.contains(it) })
                assertTrue(status.contains("127.0.0.1 (this phone only)"))
                scenario.onActivity {
                    for (lens in listOf("rear", "front")) {
                        assertFalse(it.window.decorView.findViewWithTag<CheckBox>(lens).isChecked)
                    }
                }
                if (testKey != null) {
                    val until = SystemClock.elapsedRealtime() + 45000
                    while (!done.exists() && SystemClock.elapsedRealtime() < until) SystemClock.sleep(200)
                    assertTrue("Host did not confirm NETCONF session", done.exists())
                    return
                }
                scenario.moveToState(Lifecycle.State.CREATED)
                SystemClock.sleep(1500)
                Socket("127.0.0.1", 11830).use {
                    it.soTimeout = 3000
                    assertTrue(it.getInputStream().bufferedReader().readLine().startsWith("SSH-2.0-"))
                }
                scenario.moveToState(Lifecycle.State.RESUMED)
                scenario.recreate()
                scenario.onActivity {
                    val root = it.window.decorView
                    assertEquals("Stop agent", root.findViewWithTag<Button>("toggle").text.toString())
                    assertTrue(root.findViewWithTag<EditText>("password").text.isEmpty())
                    root.findViewWithTag<Button>("toggle").performClick()
                }
            }
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync { NetconfdService.stop() }
            done.delete()
            val editor = prefs.edit()
            for (name in listOf("publicKey", "port", "background", "wake", "idle", "lenses")) {
                when (val original = saved[name]) {
                    is String -> editor.putString(name, original)
                    is Boolean -> editor.putBoolean(name, original)
                    is Int -> editor.putInt(name, original)
                    else -> editor.remove(name)
                }
            }
            editor.commit()
        }
    }
}
