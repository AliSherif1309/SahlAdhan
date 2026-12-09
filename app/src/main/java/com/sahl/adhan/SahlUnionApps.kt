package com.sahl.adhan

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.Collator
import java.util.Locale

object SahlUnionApps {
    private const val ACTION = "com.sahl.action.UNION_APP"
    private const val LABEL = "com.sahl.union.short_label"
    private const val ORDER = "com.sahl.union.order"

    private data class UnionApp(val pkgs: List<String>, val en: String, val ar: String, val repo: String, val order: Int)

    private val apps = listOf(
        UnionApp(listOf("com.sahl.phone"), "Phone", "الهاتف", "SahlPhone", 10),
        UnionApp(listOf("com.sahl.contacts"), "Contacts", "الجهات", "SahlContacts", 20),
        UnionApp(listOf("com.sahl.messages"), "Messages", "الرسائل", "SahlMessages", 30),
        UnionApp(listOf("com.sahl.camera"), "Camera", "الكاميرا", "SahlCamera", 40),
        UnionApp(listOf("com.sahl.adhan"), "Adhan", "الأذان", "SahlAdhan", 50),
        UnionApp(listOf("com.sahl.gallery"), "Gallery", "المعرض", "SahlGallery", 60),
        UnionApp(listOf("com.sahl.tasks"), "Tasks", "المهام", "SahlTasks", 70),
        UnionApp(listOf("com.sahl.voice"), "Voice", "الصوت", "SahlVoice", 80),
        UnionApp(listOf("com.sahl.tools"), "Tools", "الأدوات", "SahlTools", 90),
        UnionApp(listOf("com.aly.sahlpdf", "com.sahl.pdf"), "PDF", "PDF", "SahlPDF", 100),
        UnionApp(listOf("com.sahl.files"), "Files", "الملفات", "SahlFiles", 110),
        UnionApp(listOf("com.sahl.qibla", "com.aly.trueqibla"), "Qibla", "القبلة", "SahlQibla", 120),
        UnionApp(listOf("com.aly.sahlsync"), "Sync", "المزامنة", "SahlSync", 130),
        UnionApp(listOf("com.sahl.home"), "Home", "الرئيسية", "SahlHome", 140)
    )

    internal data class Entry(val pkg: String, val label: String, val order: Int, val activity: String? = null, val installed: Boolean = true)

    internal fun ordered(entries: List<Entry>, self: String, locale: Locale): List<Entry> {
        val collator = Collator.getInstance(locale)
        val comparator = compareBy<Entry> { it.order }
            .thenComparator { a, b -> collator.compare(a.label, b.label) }
            .thenBy { it.pkg }.thenBy { it.activity.orEmpty() }
        return entries.filter { it.pkg != self }
            .groupBy { it.pkg }.values.map { candidates ->
                candidates.sortedWith(compareByDescending<Entry> { it.activity != null }
                    .thenByDescending { it.installed }.then(comparator)).first()
            }.sortedWith(comparator)
    }

    private fun discover(c: Context): List<Entry> {
        val pm = c.packageManager
        val locale = c.resources.configuration.locales[0]
        val ar = locale.language == "ar"
        val intent = Intent(ACTION).addCategory(Intent.CATEGORY_DEFAULT)
        val flags = PackageManager.GET_META_DATA or PackageManager.MATCH_DEFAULT_ONLY
        val matches = if (Build.VERSION.SDK_INT >= 33) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, flags)
        }
        val found = matches.mapNotNull { result ->
            val ai = result.activityInfo ?: return@mapNotNull null
            if (!ai.exported || !ai.enabled || ai.packageName == c.packageName) return@mapNotNull null
            val known = apps.firstOrNull { ai.packageName in it.pkgs }
            val meta = ai.metaData
            val resId = meta?.getInt(LABEL, 0) ?: 0
            val localized = if (resId != 0) runCatching {
                val remote = c.createPackageContext(ai.packageName, 0)
                remote.createConfigurationContext(c.resources.configuration).resources.getString(resId)
            }.getOrNull() else null
            val label = known?.let { if (ar) it.ar else it.en }
                ?: localized?.takeIf { it.isNotBlank() }
                ?: result.loadLabel(pm).toString().removePrefix("Sahl ").removePrefix("سهل ")
            Entry(ai.packageName, label, meta?.getInt(ORDER, known?.order ?: Int.MAX_VALUE) ?: known?.order ?: Int.MAX_VALUE, ai.name)
        }
        val fallback = apps.filterNot { c.packageName in it.pkgs }.mapNotNull { app ->
            if (found.any { it.pkg in app.pkgs }) return@mapNotNull null
            val installed = app.pkgs.firstOrNull { pm.getLaunchIntentForPackage(it) != null }
            Entry(installed ?: app.pkgs.first(), if (ar) app.ar else app.en, app.order, installed = installed != null)
        }
        return ordered(found + fallback, c.packageName, locale)
    }

    fun strip(c: Context, textColor: Int): View {
        val pm = c.packageManager
        val density = c.resources.displayMetrics.density
        fun px(v: Float) = (v * density + 0.5f).toInt()
        val ar = c.resources.configuration.locales[0].language == "ar"
        val row = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, px(10f), 0, px(4f))
        }
        for (entry in discover(c)) {
            val item = LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(px(8f), px(4f), px(8f), px(4f))
                alpha = if (entry.installed) 1f else 0.72f
                setOnClickListener {
                    if (entry.installed) {
                        runCatching {
                            val launch = entry.activity?.let {
                                Intent(ACTION).addCategory(Intent.CATEGORY_DEFAULT).setClassName(entry.pkg, it)
                            } ?: pm.getLaunchIntentForPackage(entry.pkg)
                            launch?.let { c.startActivity(it) }
                        }
                    } else {
                        apps.firstOrNull { entry.pkg in it.pkgs }?.let { openLatestApk(c, it, ar) }
                    }
                }
            }
            val tile = FrameLayout(c).apply {
                background = GradientDrawable().apply {
                    setColor(0xFF0E4D3B.toInt())
                    cornerRadius = px(14f).toFloat()
                    setStroke(px(1.5f), 0xFFD4A359.toInt())
                }
            }
            val icon = if (entry.installed) runCatching { pm.getApplicationIcon(entry.pkg) }.getOrNull() else null
            val image = if (icon != null) ImageView(c).apply { setImageDrawable(icon) }
                else SahlUi.iconView(c, R.drawable.ic_download, 22, 0xFFD4A359.toInt())
            tile.addView(image, FrameLayout.LayoutParams(px(36f), px(36f), Gravity.CENTER))
            item.addView(tile, LinearLayout.LayoutParams(px(56f), px(56f)))
            item.addView(TextView(c).apply {
                text = entry.label
                textSize = 11f
                setTextColor(textColor)
                SahlUi.applyFont(this)
                gravity = Gravity.CENTER
                setPadding(0, px(4f), 0, 0)
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            row.addView(item, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        return HorizontalScrollView(c).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }
    }

    private fun openLatestApk(c: Context, app: UnionApp, ar: Boolean) {
        val appCtx = c.applicationContext
        Toast.makeText(
            appCtx,
            c.getString(R.string.union_downloading, if (ar) app.ar else app.en),
            Toast.LENGTH_SHORT
        ).show()

        Thread {
            val fallback = "https://github.com/AliSherif1309/${app.repo}/releases/latest"
            var con: HttpURLConnection? = null
            val target = try {
                con = (URL("https://api.github.com/repos/AliSherif1309/${app.repo}/releases/latest").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 5000
                    readTimeout = 5000
                    setRequestProperty("User-Agent", "SahlUnion")
                    setRequestProperty("Accept", "application/vnd.github+json")
                }
                if (con.responseCode in 200..299) {
                    val body = con.inputStream.bufferedReader().use { it.readText() }
                    val assets = JSONObject(body).optJSONArray("assets")
                    var apkUrl: String? = null
                    if (assets != null) {
                        for (i in 0 until assets.length()) {
                            val a = assets.getJSONObject(i)
                            val name = a.optString("name", "")
                            if (name.endsWith(".apk", ignoreCase = true)) {
                                apkUrl = a.optString("browser_download_url", "").takeIf { it.isNotEmpty() }
                                break
                            }
                        }
                    }
                    apkUrl ?: fallback
                } else fallback
            } catch (_: Exception) {
                fallback
            } finally {
                con?.disconnect()
            }

            Handler(Looper.getMainLooper()).post {
                try {
                    appCtx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: Exception) { }
            }
        }.start()
    }
}
