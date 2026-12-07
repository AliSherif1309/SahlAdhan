package com.sahl.adhan

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.net.Uri
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * Sahl Core (light) — the shared pieces every Sahl app has:
 * crash report screen, the Sahl chime, and Sahl Union (signature permission in the manifest).
 */
object SahlCore {
    const val UNION = "com.sahl.permission.UNION"

    /** Saves any crash and opens a simple report screen (works even when the main screen crashes). */
    fun catchCrashes(c: Context) {
        val app = c.applicationContext
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        if (prev is Handler) return
        Thread.setDefaultUncaughtExceptionHandler(Handler(app, prev))
    }

    private class Handler(val app: Context, val prev: Thread.UncaughtExceptionHandler?) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(t: Thread, e: Throwable) {
            try {
                val v = try { app.packageManager.getPackageInfo(app.packageName, 0).versionName } catch (x: Exception) { "?" }
                val log = "${app.packageName} v$v\n" + android.util.Log.getStackTraceString(e).take(6000)
                app.startActivity(Intent(app, SahlCrashActivity::class.java).putExtra("log", log)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
                android.os.Process.killProcess(android.os.Process.myPid())
                System.exit(10)
            } catch (x: Exception) { prev?.uncaughtException(t, e) }
        }
    }

    /** The Sahl chime — the shared notification sound of every Sahl app (res/raw/sahl_chime). */
    fun chime(c: Context): Uri = Uri.parse("android.resource://${c.packageName}/raw/sahl_chime")

    fun chimeChannel(c: Context, id: String, name: String, importance: Int = NotificationManager.IMPORTANCE_HIGH) =
        NotificationChannel(id, name, importance).apply {
            setSound(chime(c), AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
        }
}

/** Crash-report screen styled with SahlUi and edge-to-edge insets. */
class SahlCrashActivity : Activity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase.localized())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SahlUi.applySystemBarAppearance(this)
        val log = intent.getStringExtra("log") ?: getString(R.string.crash_no_report)
        val pad = SahlUi.dp(this, 16f)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(getColor(R.color.bg))
            setPadding(pad, pad, pad, pad)
            setOnApplyWindowInsetsListener { v, insets ->
                val (l, t, r, b) = if (android.os.Build.VERSION.SDK_INT >= 30) {
                    val ins = insets.getInsets(
                        android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout(),
                    )
                    intArrayOf(ins.left, ins.top, ins.right, ins.bottom)
                } else {
                    @Suppress("DEPRECATION")
                    intArrayOf(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
                }
                v.setPadding(pad + l, pad + t, pad + r, pad + b)
                insets
            }
        }
        box.addView(
            SahlUi.text(this, getString(R.string.crash_title), 22f, getColor(R.color.emerald), true).apply {
                setPadding(0, 0, 0, SahlUi.dp(this@SahlCrashActivity, 12f))
            },
        )
        box.addView(
            SahlUi.pillButton(this, getString(R.string.crash_copy), primary = true) {
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("crash", log))
                Toast.makeText(this@SahlCrashActivity, getString(R.string.crash_copied), Toast.LENGTH_SHORT).show()
            },
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = SahlUi.dp(this@SahlCrashActivity, 12f) },
        )
        val card = ScrollView(this).apply {
            setPadding(pad, pad, pad, pad)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(getColor(R.color.card))
                cornerRadius = SahlUi.dpf(this@SahlCrashActivity, 18f)
            }
            addView(
                TextView(this@SahlCrashActivity).apply {
                    text = log
                    textSize = 11.5f
                    setTextColor(getColor(R.color.text))
                    SahlUi.applyFont(this)
                    setTextIsSelectable(true)
                },
            )
        }
        box.addView(card, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(box)
    }
}
