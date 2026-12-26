package com.sahl.adhan

import android.Manifest
import android.app.Activity
import android.app.Dialog
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.InputStreamReader
import java.time.ZoneId
import java.util.concurrent.Executors

internal object AdhanBackup {
    private const val VERSION = 1
    private const val APP_ID = "com.sahl.adhan"
    const val MAX_CHARS = 64 * 1024

    private val soundKeys = mapOf(
        "fullSound" to Sounds.full.map { it.key },
        "fajrSound" to Sounds.fajr.map { it.key },
        "shortSound" to Sounds.short.map { it.key },
        "iqamaSound" to Sounds.short.map { it.key },
        "preAdhanSound" to Sounds.short.map { it.key },
    )

    // An allowlist keeps future caches and device-specific state out of schema version 1.
    private val defaults: Map<String, Any> = buildMap {
        putAll(mapOf(
            "h24" to false, "city" to 0, "method" to 0, "hanafi" to false, "lang" to "ar",
            "fullSound" to "adhan_beautiful", "fajrSound" to "same", "shortSound" to "takbir",
            "iqamaSound" to "chime_soft", "preAdhanSound" to "chime_soft", "adhanVolPct" to 80,
            "hijriOffset" to 0, "imsakMin" to 10, "dndStartAtIqama" to false,
            "dndDurationMin" to 20, "dndJumuahMin" to 45, "banner" to true, "officialSync" to true,
            "tasbih_mode" to 0, "tasbih_count" to 0, "tasbih_total" to 0, "ruqyahPos" to 0,
            "adhkar_font_sp" to 21,
        ))
        Options.defaults.forEach { (key, value) -> put("opt_$key", value) }
        for (category in listOf("morning", "evening", "post_salah", "sleep", "duas")) put("adhkar_pos_$category", 0)
        for ((i, minutes) in listOf(25, 20, 20, 10, 20).withIndex()) {
            put("iq_on$i", true)
            put("iq$i", minutes)
            put("pre_on$i", true)
            put("pre$i", 15)
            put("dnd_on$i", true)
            put("adj$i", 0)
        }
        for (i in 0..6) put("alert$i", if (i < 5) ALERT_FULL else ALERT_SHORT)
    }
    private val allowed = defaults + mapOf(
        "numeral_style" to "",
        "c_name" to "", "c_lat" to 0f, "c_lng" to 0f, "c_tz" to "",
        "c_qch" to 0, "c_country" to "", "c_elev" to 0f,
    )

    fun snapshot(stored: Map<String, *>): Map<String, Any?> = defaults + stored

    private fun isDeviceBound(key: String, value: Any?): Boolean =
        value is String && (value.startsWith("file://", ignoreCase = true) ||
            (key in soundKeys && Sounds.isCustom(value)))

    fun restoreValues(stored: Map<String, *>, validated: Map<String, Any>): Map<String, Any> =
        validated.filterKeys { key -> !isDeviceBound(key, stored[key]) }

    private fun valid(key: String, value: Any): Boolean {
        val expected = allowed[key] ?: return false
        if (value::class != expected::class || isDeviceBound(key, value)) return false
        soundKeys[key]?.let { return value in it }
        return when (key) {
            "lang" -> value in listOf("ar", "en", "system")
            "numeral_style" -> value in listOf(NumeralFormatter.STYLE_ARABIC, NumeralFormatter.STYLE_WESTERN)
            "adhkar_font_sp" -> (value as Int) in 17..30
            "city" -> (value as Int) in 0..PrayerCalc.cities.size
            "method" -> (value as Int) in PrayerCalc.methods.indices
            "c_tz" -> runCatching { ZoneId.of(value as String) }.isSuccess
            "c_lat" -> (value as Float) in -90f..90f
            "c_lng" -> (value as Float) in -180f..180f
            "c_elev" -> (value as Float).isFinite()
            "c_qch" -> value == 0 || PrayerCalc.cities.any { it.qch == value }
            "hijriOffset" -> (value as Int) in -2..2
            "dndDurationMin" -> (value as Int) in 5..60
            "dndJumuahMin" -> (value as Int) in 15..90
            "imsakMin" -> (value as Int) in 5..30
            "adhanVolPct" -> (value as Int) in 20..100
            "tasbih_mode" -> (value as Int) in 0..3
            else -> when {
                key.startsWith("alert") -> (value as Int) in ALERT_FULL..ALERT_OFF
                key.startsWith("adj") -> (value as Int) in -15..15
                key.matches(Regex("(iq|pre)[0-4]")) -> (value as Int) in 1..120
                else -> true
            }
        }
    }

    fun encode(prefs: Map<String, *>): String {
        val payload = JSONObject()
        for ((key, value) in prefs.toSortedMap()) {
            if (value != null && valid(key, value)) payload.put(key, encodeValue(value))
        }
        require(payload.length() > 0)
        return JSONObject()
            .put("schemaVersion", VERSION)
            .put("appId", APP_ID)
            .put("preferences", payload)
            .toString(2)
    }

    fun decode(source: String): Map<String, Any> {
        require(source.length <= MAX_CHARS)
        StrictJson(source).validate()
        val root = JSONObject(source)
        require(root.length() == 3 && root.get("schemaVersion") == VERSION && root.get("appId") == APP_ID)
        val payload = root.getJSONObject("preferences")
        require(payload.length() > 0)
        return payload.keys().asSequence().associateWith { key ->
            val value = decodeValue(payload.getJSONObject(key))
            require(valid(key, value))
            value
        }
    }

    internal fun encodeValue(value: Any): JSONObject {
        val (type, encoded) = when (value) {
            is Boolean -> "Boolean" to value
            is Int -> "Int" to value
            // Text preserves Long width and Float signed zero on both Android and the JVM.
            is Long -> "Long" to value.toString()
            is Float -> "Float" to value.also { require(it.isFinite()) }.toString()
            is String -> "String" to value
            is Set<*> -> "StringSet" to JSONArray(value.map { it as String }.sorted())
            else -> error("Unsupported preference type")
        }
        return JSONObject().put("type", type).put("value", encoded)
    }

    internal fun decodeValue(entry: JSONObject): Any {
        require(entry.length() == 2)
        val value = entry.get("value")
        return when (entry.get("type")) {
            "Boolean" -> value as Boolean
            "Int" -> value as Int
            "Long" -> (value as String).toLong()
            "Float" -> (value as String).toFloat().also { require(it.isFinite()) }
            "String" -> value as String
            "StringSet" -> (value as JSONArray).let { array ->
                (0 until array.length()).map { array.get(it) as String }.toSet()
                    .also { require(it.size == array.length()) }
            }
            else -> error("Unsupported preference type")
        }
    }

    // Android JSONObject accepts extensions such as single quotes and trailing separators.
    // Validate standard syntax, duplicate object keys and nesting before decoding values.
    private class StrictJson(private val source: String) {
        private val tokens = TOKEN.matcher(source)
        private var position = 0

        fun validate() {
            objectValue(0)
            whitespace()
            require(position == source.length)
        }

        private fun objectValue(depth: Int) {
            require(depth < 8)
            take('{')
            val keys = mutableSetOf<String>()
            if (consume('}')) return
            do {
                val key = token()
                require(key.startsWith('"') && keys.add(JSONTokener(key).nextValue() as String))
                take(':')
                value(depth + 1)
            } while (consume(','))
            take('}')
        }

        private fun value(depth: Int) {
            require(depth < 8)
            whitespace()
            when (source.getOrNull(position)) {
                '{' -> objectValue(depth)
                '[' -> {
                    take('[')
                    if (consume(']')) return
                    do { value(depth + 1) } while (consume(','))
                    take(']')
                }
                else -> token()
            }
        }

        private fun token(): String {
            whitespace()
            tokens.region(position, source.length)
            require(tokens.lookingAt())
            position = tokens.end()
            return tokens.group()
        }

        private fun whitespace() {
            while (position < source.length && source[position] in " \t\r\n") position++
        }

        private fun consume(char: Char): Boolean {
            whitespace()
            if (source.getOrNull(position) != char) return false
            position++
            return true
        }

        private fun take(char: Char) { require(consume(char)) }

        companion object {
            private val TOKEN = java.util.regex.Pattern.compile(
                """"(?:[^"\\\x00-\x1f]++|\\(?:["\\/bfnrt]|u[0-9a-fA-F]{4}))*+"|true|false|null|-?(?:0|[1-9][0-9]*)(?:\.[0-9]+)?(?:[eE][+-]?[0-9]+)?"""
            )
        }
    }
}

internal object AdhanReadiness {
    enum class Status { READY, SETUP, OPTIONAL }

    data class State(
        val sdk: Int,
        val exactAllowed: Boolean,
        val notificationsEnabled: Boolean,
        val notificationPermission: Boolean,
        val unrestrictedBattery: Boolean,
        val fineLocation: Boolean,
        val coarseLocation: Boolean,
        val locationEnabled: Boolean,
        val autoLocation: Boolean,
        val backgroundLocation: Boolean,
        val dndAccess: Boolean,
    )

    data class Result(
        val alarms: Status,
        val notifications: Status,
        val battery: Status,
        val location: Status,
        val background: Status?,
        val dnd: Status,
    )

    fun evaluate(state: State): Result = with(state) {
        Result(
            alarms = ready(sdk < 31 || exactAllowed),
            notifications = ready(notificationsEnabled && (sdk < 33 || notificationPermission)),
            battery = ready(unrestrictedBattery),
            location = when {
                fineLocation && locationEnabled -> Status.READY
                !autoLocation -> Status.OPTIONAL
                else -> Status.SETUP
            },
            background = if (autoLocation && sdk >= 29) optional(backgroundLocation && (fineLocation || coarseLocation)) else null,
            dnd = optional(dndAccess),
        )
    }

    private fun ready(value: Boolean) = if (value) Status.READY else Status.SETUP
    private fun optional(value: Boolean) = if (value) Status.READY else Status.OPTIONAL
}

internal class AdhanToolsHub(private val activity: Activity) {
    companion object {
        const val EXPORT = 30
        const val IMPORT = 31
        private const val NOTIFICATIONS = 32
        private const val LOCATION = 33
        private const val BACKGROUND_LOCATION = 34
        private val backupWorker = Executors.newSingleThreadExecutor()
    }

    private var sheet: Dialog? = null
    private var rows: LinearLayout? = null
    private var backupBusy = false

    fun showPermissions() {
        val content = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        rows = content
        refreshPermissions()
        sheet = SahlUi.sahlBottomSheet(
            activity, activity.getString(R.string.tools_setup), content, activity.getString(R.string.tools_close),
        ).apply {
            setOnDismissListener {
                if (sheet === this) {
                    sheet = null
                    rows = null
                }
            }
        }
    }

    fun dismissPermissions() {
        sheet?.dismiss()
        sheet = null
        rows = null
    }

    private fun granted(permission: String) =
        activity.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    fun refreshPermissions() {
        val content = rows ?: return
        val sdk = Build.VERSION.SDK_INT
        val permissions = AdhanReadiness.State(
            sdk = sdk,
            exactAllowed = Scheduler.canExact(activity),
            notificationsEnabled = activity.getSystemService(NotificationManager::class.java).areNotificationsEnabled(),
            notificationPermission = sdk < 33 || granted(Manifest.permission.POST_NOTIFICATIONS),
            unrestrictedBattery = activity.getSystemService(PowerManager::class.java)
                .isIgnoringBatteryOptimizations(activity.packageName),
            fineLocation = AutoLocation.hasFinePermission(activity),
            coarseLocation = granted(Manifest.permission.ACCESS_COARSE_LOCATION),
            locationEnabled = locationEnabled(),
            autoLocation = Prefs(activity).opt("auto_location"),
            backgroundLocation = AutoLocation.hasBackgroundPermission(activity),
            dndAccess = PrayerQuietMode.hasAccess(activity),
        )
        val result = AdhanReadiness.evaluate(permissions)
        content.removeAllViews()
        row(content, R.string.tools_alarms, result.alarms, action = R.string.tools_fix) {
            openSettings(packageIntent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM))
        }
        row(content, R.string.tools_notifications, result.notifications, action = R.string.tools_fix) {
            if (sdk >= 33 && !permissions.notificationPermission) {
                activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), NOTIFICATIONS)
            } else {
                notificationSettings()
            }
        }
        row(content, R.string.tools_battery, result.battery, R.string.tools_battery_hint, R.string.tools_status_setup) {
            openSettings(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
        val locationHint = when {
            result.location == AdhanReadiness.Status.OPTIONAL -> R.string.tools_manual_location
            !permissions.locationEnabled -> R.string.tools_location_off
            permissions.coarseLocation && !permissions.fineLocation -> R.string.tools_location_approximate
            else -> null
        }
        row(content, R.string.tools_location, result.location, locationHint,
            if (result.location == AdhanReadiness.Status.OPTIONAL) null else R.string.tools_fix,
        ) {
            if (!permissions.locationEnabled) {
                openSettings(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            } else {
                activity.requestPermissions(
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), LOCATION,
                )
            }
        }
        result.background?.let { status ->
            row(content, R.string.tools_background_location, status, action =
                if (permissions.fineLocation || permissions.coarseLocation) R.string.tools_status_setup else null,
            ) {
                if (sdk == 29) {
                    activity.requestPermissions(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), BACKGROUND_LOCATION)
                } else {
                    openSettings(packageIntent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS))
                }
            }
        }
        row(content, R.string.tools_dnd, result.dnd, action = R.string.tools_status_setup) {
            openSettings(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        }
    }

    private fun locationEnabled(): Boolean {
        val manager = activity.getSystemService(LocationManager::class.java)
        return if (Build.VERSION.SDK_INT >= 28) manager.isLocationEnabled else {
            manager.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        }
    }

    private fun row(
        parent: LinearLayout,
        title: Int,
        status: AdhanReadiness.Status,
        hint: Int? = null,
        action: Int? = null,
        onClick: () -> Unit,
    ) {
        val night = SahlUi.isNight(activity)
        val (label, background, color) = when (status) {
            AdhanReadiness.Status.READY -> Triple(R.string.tools_status_ready, 0x261E8A70, activity.getColor(R.color.emerald))
            AdhanReadiness.Status.SETUP -> Triple(R.string.tools_status_setup, 0x269B6912,
                if (night) 0xFFFFD579.toInt() else 0xFF795008.toInt())
            AdhanReadiness.Status.OPTIONAL -> Triple(R.string.tools_status_optional, 0x206C8279, activity.getColor(R.color.sub))
        }
        val line = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8f), 0, dp(8f))
        }
        val textColumn = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPaddingRelative(0, 0, dp(8f), 0)
            addView(SahlUi.text(activity, activity.getString(title), 15f, activity.getColor(R.color.text), true))
            hint?.let { addView(SahlUi.text(activity, activity.getString(it), 12f, activity.getColor(R.color.sub))) }
        }
        val actions = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
        }
        val pill = SahlUi.statusPill(activity, activity.getString(label), background, color)
        (pill.getChildAt(0) as TextView).keepOnOneLine()
        actions.addView(pill, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        if (action != null && status != AdhanReadiness.Status.READY) {
            val button = SahlUi.pillButton(activity, activity.getString(action), compact = true, onClick = onClick)
            button.findViewWithTag<TextView>("label").keepOnOneLine()
            button.contentDescription = activity.getString(R.string.tools_action_description,
                activity.getString(action), activity.getString(title))
            actions.addView(button, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                topMargin = dp(4f)
            })
        }
        line.addView(textColumn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        line.addView(actions, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        parent.addView(line, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    private fun TextView.keepOnOneLine() {
        isSingleLine = true
        maxLines = 1
        ellipsize = null
        layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
    }

    private fun dp(value: Float) = SahlUi.dp(activity, value)

    private fun packageIntent(action: String) = Intent(action, Uri.fromParts("package", activity.packageName, null))

    private fun launch(intent: Intent): Boolean = try {
        activity.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }

    private fun openSettings(intent: Intent) {
        if (!launch(intent) && !launch(packageIntent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS))) {
            toast(R.string.tools_open_error)
        }
    }

    private fun notificationSettings() = openSettings(
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName),
    )

    fun onPermissionsResult(request: Int, grants: IntArray) {
        if (grants.isNotEmpty()) {
            when (request) {
                NOTIFICATIONS -> if (!granted(Manifest.permission.POST_NOTIFICATIONS) &&
                    !activity.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) {
                    notificationSettings()
                }
                LOCATION -> if (!AutoLocation.hasFinePermission(activity) &&
                    !activity.shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)) {
                    openSettings(packageIntent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS))
                }
                BACKGROUND_LOCATION -> if (!AutoLocation.hasBackgroundPermission(activity)) {
                    openSettings(packageIntent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS))
                }
            }
        }
        refreshPermissions()
    }

    fun pickBackup(request: Int) {
        if (backupBusy) return
        val intent = if (request == EXPORT) {
            Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json")
                .putExtra(Intent.EXTRA_TITLE, "sahl-adhan-backup.json")
        } else {
            Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
                .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/json", "text/plain", "application/octet-stream"))
        }.addCategory(Intent.CATEGORY_OPENABLE)
        try {
            activity.startActivityForResult(intent, request)
        } catch (_: ActivityNotFoundException) {
            toast(R.string.tools_open_error)
        } catch (_: SecurityException) {
            toast(R.string.tools_open_error)
        }
    }

    fun onDocument(request: Int, uri: Uri, onRestored: () -> Unit) {
        if (request == EXPORT) {
            runBackup(R.string.tools_export_failed, {
                val json = AdhanBackup.encode(AdhanBackup.snapshot(it.all))
                check(json.length <= AdhanBackup.MAX_CHARS)
                checkNotNull(activity.contentResolver.openOutputStream(uri, "wt")).bufferedWriter(Charsets.UTF_8)
                    .use { writer -> writer.write(json) }
            }) { toast(R.string.tools_exported) }
        } else {
            SahlUi.sahlDialog(
                activity,
                title = activity.getString(R.string.tools_import),
                message = activity.getString(R.string.tools_import_confirm),
                positiveLabel = activity.getString(R.string.tools_restore),
                negativeLabel = activity.getString(R.string.tools_cancel),
                onPositive = {
                    runBackup(R.string.tools_import_failed, { prefs ->
                        val json = readBackup(uri)
                        val validated = AdhanBackup.decode(json)
                        val values = AdhanBackup.restoreValues(prefs.all, validated)
                        if (values.isNotEmpty()) writeBackup(prefs, values)
                        values.size
                    }) { count ->
                        onRestored()
                        val localized = activity.applicationContext.localized()
                        val number = java.text.NumberFormat.getIntegerInstance(localized.resources.configuration.locales[0])
                            .format(count)
                        Toast.makeText(localized, localized.getString(R.string.tools_restored, number), Toast.LENGTH_SHORT).show()
                    }
                },
            )
        }
    }

    private fun readBackup(uri: Uri): String =
        checkNotNull(activity.contentResolver.openInputStream(uri)).use { input ->
            InputStreamReader(input, Charsets.UTF_8.newDecoder()).buffered().use { reader ->
                val buffer = CharArray(4096)
                buildString {
                    while (true) {
                        val count = reader.read(buffer)
                        if (count == -1) break
                        require(length + count <= AdhanBackup.MAX_CHARS)
                        append(buffer, 0, count)
                    }
                }
            }
        }

    private fun writeBackup(prefs: SharedPreferences, values: Map<String, Any>) {
        val editor = prefs.edit()
        for ((key, value) in values) {
            when (value) {
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is String -> editor.putString(key, value)
                is Set<*> -> editor.putStringSet(key, value.map { it as String }.toSet())
            }
        }
        editor.apply()
    }

    private fun <T> runBackup(error: Int, operation: (SharedPreferences) -> T, finished: (T) -> Unit) {
        if (backupBusy) return
        backupBusy = true
        val app = activity.applicationContext
        backupWorker.execute {
            val result = runCatching { operation(app.getSharedPreferences("sahl", Context.MODE_PRIVATE)) }
            activity.runOnUiThread {
                backupBusy = false
                result.fold(finished) { if (!activity.isDestroyed) toast(error) }
            }
        }
    }

    private fun toast(message: Int) = Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
}
