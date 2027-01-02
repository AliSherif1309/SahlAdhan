package com.sahl.adhan

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.Toast
import java.util.Locale

/**
 * Pure-platform Smart Car Mode engine:
 * - Speaks the authentic Travel Dua (دعاء الركوب) via offline Android TextToSpeech on car connect
 *   with a configurable cooldown so brief reconnects never spam.
 * - Posts a car-safe notification with 1-tap Play/Stop Morning or Evening Adhkar matching
 *   the live Sahl Union time_of_day_period.
 * - Gracefully degrades if no TTS engine is installed.
 */
object CarAdhkarEngine {
    const val PREF_TRAVEL_DUA = "car_travel_dua"
    const val PREF_ADHKAR_PROMPT = "car_adhkar_prompt"
    const val PREF_IGNORE_SILENT = "car_ignore_silent"
    const val PREF_COOLDOWN_MIN = "car_cooldown_min"
    const val PREF_LAST_TRIGGER_MS = "car_last_trigger_ms"

    const val DEFAULT_COOLDOWN_MIN = 30
    val COOLDOWN_OPTIONS = listOf(15, 30, 60)

    const val TRAVEL_DUA_AR =
        "سُبْحَانَ الَّذِي سَخَّرَ لَنَا هَذَا وَمَا كُنَّا لَهُ مُقْرِنِينَ، وَإِنَّا إِلَى رَبِّنَا لَمُنْقَلِبُونَ. " +
            "اللَّهُمَّ إِنَّا نَسْأَلُكَ فِي سَفَرِنَا هَذَا الْبِرَّ وَالتَّقْوَى، وَمِنَ الْعَمَلِ مَا تَرْضَى، " +
            "اللَّهُمَّ هَوِّنْ عَلَيْنَا سَفَرَنَا هَذَا وَاطْوِ عَنَّا بُعْدَهُ."

    const val TRAVEL_DUA_EN =
        "Glory be to Him who has subjected this to us, and we could never have done it by ourselves, " +
            "and to our Lord we shall surely return. O Allah, we ask You in this journey for righteousness and piety, " +
            "and for deeds that please You. O Allah, make this journey easy for us and shorten its distance."

    @Volatile
    private var tts: TextToSpeech? = null

    @Volatile
    private var isSpeaking = false

    private val mainHandler = Handler(Looper.getMainLooper())

    internal fun shouldTrigger(
        nowMs: Long,
        lastTriggerMs: Long,
        cooldownMinutes: Int,
    ): Boolean {
        if (lastTriggerMs <= 0L) return true
        val cooldownMs = cooldownMinutes.coerceAtLeast(1) * 60_000L
        return (nowMs - lastTriggerMs) >= cooldownMs
    }

    /** Maps live Sahl Union period to "MORNING" or "EVENING" offline adhkar collection. */
    internal fun resolveAdhkarPeriod(timeOfDayPeriod: String): String = when (timeOfDayPeriod) {
        SahlPrayerStateContract.PERIOD_EVENING,
        SahlPrayerStateContract.PERIOD_NIGHT,
        -> SahlPrayerStateContract.PERIOD_EVENING
        else -> SahlPrayerStateContract.PERIOD_MORNING
    }

    fun isCarAudioConnected(ctx: Context): Boolean {
        if (CarConnectionDetector.isCarConnected(ctx)) return true
        return try {
            val am = ctx.getSystemService(AudioManager::class.java) ?: return false
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { dev ->
                dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    dev.type == AudioDeviceInfo.TYPE_BLE_HEADSET
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun isMutedForCar(ctx: Context): Boolean {
        val prefs = Prefs(ctx)
        if (prefs.carIgnoreSilent) return false
        val am = ctx.getSystemService(AudioManager::class.java) ?: return false
        return am.ringerMode != AudioManager.RINGER_MODE_NORMAL
    }

    /**
     * Entry point invoked when car mode / car audio connection is detected.
     * Respects user toggles, cooldown, and silent/DND state.
     */
    fun onCarConnected(ctx: Context, force: Boolean = false): Boolean {
        val app = ctx.applicationContext ?: ctx
        val prefs = Prefs(app)
        if (!prefs.carTravelDua && !prefs.carAdhkarPrompt) return false

        val nowMs = System.currentTimeMillis()
        if (!force && !shouldTrigger(nowMs, prefs.carLastTriggerMs, prefs.carCooldownMin)) {
            return false
        }
        prefs.carLastTriggerMs = nowMs

        if (prefs.carTravelDua && (force || !isMutedForCar(app))) {
            speakTravelDua(app)
        }
        if (prefs.carAdhkarPrompt) {
            val state = runCatching { SahlPrayerState.fromPrefs(prefs) }.getOrNull()
            val period = resolveAdhkarPeriod(state?.timeOfDayPeriod ?: SahlPrayerStateContract.PERIOD_MORNING)
            CarNotifications.postAdhkarPrompt(app, period)
        }
        return true
    }

    fun speakTravelDua(ctx: Context) {
        val app = ctx.applicationContext ?: ctx
        val isAr = Names.isArabic(app.localized())
        val text = if (isAr) TRAVEL_DUA_AR else TRAVEL_DUA_EN
        speakLines(app, listOf(text), if (isAr) Locale("ar") else Locale.ENGLISH)
    }

    fun playAdhkar(ctx: Context, period: String) {
        val app = ctx.applicationContext ?: ctx
        val resolved = resolveAdhkarPeriod(period)
        val collection = if (resolved == SahlPrayerStateContract.PERIOD_EVENING) {
            AdhkarData.evening
        } else {
            AdhkarData.morning
        }
        // Recite concise authentic Arabic adhkar sequentially offline
        val lines = collection.map { it.text.replace("۝", " ") }
        speakLines(app, lines, Locale("ar"))
    }

    fun stop(ctx: Context? = null) {
        isSpeaking = false
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
        if (ctx != null) {
            runCatching {
                ctx.getSystemService(android.app.NotificationManager::class.java)
                    ?.cancel(CarNotifications.NOTIF_ID_ADHKAR)
            }
        }
    }

    private fun speakLines(app: Context, lines: List<String>, locale: Locale) {
        if (lines.isEmpty()) return
        mainHandler.post {
            stop(null)
            isSpeaking = true
            try {
                lateinit var engine: TextToSpeech
                engine = TextToSpeech(app) { status ->
                    if (!isSpeaking) {
                        runCatching { engine.shutdown() }
                        return@TextToSpeech
                    }
                    if (status != TextToSpeech.SUCCESS) {
                        isSpeaking = false
                        return@TextToSpeech
                    }
                    runCatching {
                        val langResult = engine.setLanguage(locale)
                        if (langResult == TextToSpeech.LANG_MISSING_DATA ||
                            langResult == TextToSpeech.LANG_NOT_SUPPORTED
                        ) {
                            // Fall back gracefully to device default locale
                            engine.language = Locale.getDefault()
                        }
                        engine.setSpeechRate(0.92f)
                        engine.setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build(),
                        )
                        lines.forEachIndexed { idx, line ->
                            val mode = if (idx == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                            engine.speak(line, mode, null, "sahl_car_$idx")
                        }
                    }.onFailure {
                        isSpeaking = false
                    }
                }
                tts = engine
            } catch (_: Throwable) {
                isSpeaking = false
            }
        }
    }

    /** Opens the Smart Car Mode settings bottom sheet built with pure SahlUi components. */
    fun showSettingsSheet(activity: Activity) {
        val prefs = Prefs(activity)
        val dp = activity.resources.displayMetrics.density
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }

        content.addView(
            SahlUi.text(
                activity,
                activity.getString(R.string.car_mode_sheet_sub),
                13f,
                activity.getColor(R.color.sub),
            ).apply {
                setPadding(0, 0, 0, (10 * dp).toInt())
            },
        )

        content.addView(
            SahlUi.SahlToggleRow(
                ctx = activity,
                label = activity.getString(R.string.car_travel_dua_toggle),
                checked = prefs.carTravelDua,
                textSizeSp = 15f,
                subtitle = activity.getString(R.string.car_travel_dua_sub),
            ) { on ->
                prefs.carTravelDua = on
            },
        )

        content.addView(
            SahlUi.SahlToggleRow(
                ctx = activity,
                label = activity.getString(R.string.car_adhkar_prompt_toggle),
                checked = prefs.carAdhkarPrompt,
                textSizeSp = 15f,
                subtitle = activity.getString(R.string.car_adhkar_prompt_sub),
            ) { on ->
                prefs.carAdhkarPrompt = on
            },
        )

        content.addView(
            SahlUi.SahlToggleRow(
                ctx = activity,
                label = activity.getString(R.string.car_ignore_silent_toggle),
                checked = prefs.carIgnoreSilent,
                textSizeSp = 14f,
            ) { on ->
                prefs.carIgnoreSilent = on
            },
        )

        // Cooldown selector
        content.addView(
            SahlUi.text(
                activity,
                activity.getString(R.string.car_cooldown_label),
                13.5f,
                activity.getColor(R.color.text),
                true,
            ).apply {
                setPadding(0, (12 * dp).toInt(), 0, (6 * dp).toInt())
            },
        )
        val cooldownRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val chips = mutableListOf<LinearLayout>()
        fun updateCooldownChips() {
            COOLDOWN_OPTIONS.forEachIndexed { idx, mins ->
                val active = prefs.carCooldownMin == mins
                val chip = chips[idx]
                SahlUi.stylePillButton(chip, active)
            }
        }
        COOLDOWN_OPTIONS.forEachIndexed { idx, mins ->
            val label = NumeralFormatter.format(activity, activity.getString(R.string.minutes_short, mins))
            val btn = SahlUi.pillButton(
                activity,
                label,
                primary = prefs.carCooldownMin == mins,
                compact = true,
            ) {
                prefs.carCooldownMin = mins
                updateCooldownChips()
            }
            chips.add(btn)
            cooldownRow.addView(
                btn,
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                    if (idx < COOLDOWN_OPTIONS.lastIndex) marginEnd = (6 * dp).toInt()
                },
            )
        }
        content.addView(cooldownRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        // Action buttons
        val actionsRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = (14 * dp).toInt()
            }
        }
        actionsRow.addView(
            SahlUi.pillButton(
                activity,
                activity.getString(R.string.car_test_travel_dua),
                iconRes = R.drawable.ic_play,
                primary = true,
                compact = true,
            ) {
                speakTravelDua(activity)
                Toast.makeText(activity, activity.getString(R.string.car_test_travel_dua_toast), Toast.LENGTH_SHORT).show()
            },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = (6 * dp).toInt() },
        )
        actionsRow.addView(
            SahlUi.pillButton(
                activity,
                activity.getString(R.string.stop),
                iconRes = R.drawable.ic_stop,
                compact = true,
            ) {
                stop(activity)
            },
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT),
        )
        content.addView(actionsRow)

        SahlUi.sahlBottomSheet(
            activity,
            activity.getString(R.string.car_mode_sheet_title),
            content,
            activity.getString(R.string.tools_close),
        )
    }
}
