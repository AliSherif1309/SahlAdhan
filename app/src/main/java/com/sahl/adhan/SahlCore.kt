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

/**
 * Bare-bones crash-report screen: ZERO dependency on SahlUi, custom themes, R.font.thmanyah,
 * Prefs/localized(), or WindowInsetsController so it ALWAYS opens and displays the stack trace
 * even if the main app's theme, resources, or UI helpers break.
 */
class SahlCrashActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val noReport = runCatching { getString(R.string.crash_no_report) }.getOrDefault("No report")
        val log = runCatching { intent?.getStringExtra("log") }.getOrNull() ?: noReport
        val titleText = runCatching { getString(R.string.crash_title) }.getOrDefault("Sahl crash report")
        val copyLabel = runCatching { getString(R.string.crash_copy) }.getOrDefault("Copy report")
        val copiedMsg = runCatching { getString(R.string.crash_copied) }.getOrDefault("Copied")

        val density = runCatching { resources.displayMetrics.density }.getOrDefault(2f)
        val pad = (16f * density).toInt().coerceAtLeast(16)
        val bgColor = runCatching { getColor(R.color.bg) }.getOrDefault(0xFFF7F5EE.toInt())
        val cardColor = runCatching { getColor(R.color.card) }.getOrDefault(0xFFFFFFFF.toInt())
        val titleColor = runCatching { getColor(R.color.emerald) }.getOrDefault(0xFF0B5D4B.toInt())
        val bodyColor = runCatching { getColor(R.color.text) }.getOrDefault(0xFF1B2A26.toInt())

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            runCatching { setBackgroundColor(bgColor) }
            setPadding(pad, pad, pad, pad)
            runCatching {
                setOnApplyWindowInsetsListener { v, insets ->
                    runCatching {
                        val (l, t, r, b) = if (android.os.Build.VERSION.SDK_INT >= 30) {
                            val ins = insets.getInsets(
                                android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout(),
                            )
                            intArrayOf(ins.left, ins.top, ins.right, ins.bottom)
                        } else {
                            @Suppress("DEPRECATION")
                            intArrayOf(
                                insets.systemWindowInsetLeft,
                                insets.systemWindowInsetTop,
                                insets.systemWindowInsetRight,
                                insets.systemWindowInsetBottom,
                            )
                        }
                        v.setPadding(pad + l, pad + t, pad + r, pad + b)
                    }
                    insets
                }
            }
        }

        box.addView(
            TextView(this).apply {
                text = titleText
                textSize = 22f
                runCatching { setTextColor(titleColor) }
                setPadding(0, 0, 0, (12f * density).toInt())
            },
        )

        box.addView(
            Button(this).apply {
                text = copyLabel
                setOnClickListener {
                    runCatching {
                        getSystemService(ClipboardManager::class.java)
                            ?.setPrimaryClip(ClipData.newPlainText("crash", log))
                        Toast.makeText(this@SahlCrashActivity, copiedMsg, Toast.LENGTH_SHORT).show()
                    }
                }
            },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = (12f * density).toInt() },
        )

        val scroll = ScrollView(this).apply {
            setPadding(pad, pad, pad, pad)
            runCatching { setBackgroundColor(cardColor) }
            addView(
                TextView(this@SahlCrashActivity).apply {
                    text = log
                    textSize = 11.5f
                    runCatching { setTextColor(bodyColor) }
                    runCatching { setTextIsSelectable(true) }
                },
            )
        }
        box.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(box)
    }
}

