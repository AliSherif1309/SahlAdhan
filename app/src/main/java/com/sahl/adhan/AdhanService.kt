package com.sahl.adhan

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings

/** Plays the adhan or iqama to the end with Stop, volume-down, and flip-face-down controls, even when locked. */
class AdhanService : Service(), SensorEventListener {
    private var player: MediaPlayer? = null
    private var silentTrack: AudioTrack? = null
    private var session: MediaSession? = null
    private var volumeReceiver: BroadcastReceiver? = null
    private var volumeObserver: ContentObserver? = null
    private var volumePoll: Runnable? = null
    private var sensors: SensorManager? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private val handler by lazy { Handler(mainLooper) }

    private var bumpedMusic = false
    private var stopping = false
    private var faceDownSince = 0L
    private var faceUpSeen = false
    private var focusRequest: AudioFocusRequest? = null
    private var savedAlarmVol: Int = -1
    private var fadeRunnable: Runnable? = null
    private var maxPlayWatchdog: Runnable? = null

    private fun startSilentMusicTrack(): AudioTrack? = try {
        val rate = 44100
        val minBuf = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            .coerceAtLeast(4096)
        val bufBytes = ((minBuf + 1) / 2) * 2
        val frames = bufBytes / 2
        val silence = ByteArray(bufBytes)
        AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(rate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(bufBytes)
            .build()
            .apply {
                write(silence, 0, silence.size)
                setLoopPoints(0, frames, -1)
                play()
            }
    } catch (_: Exception) {
        null
    }

    private fun ringerRank(mode: Int) = when (mode) {
        AudioManager.RINGER_MODE_NORMAL -> 2
        AudioManager.RINGER_MODE_VIBRATE -> 1
        else -> 0
    }

    /**
     * Volume down → stop.
     *
     * On Android 12+, remote MediaSession VolumeProvider no longer receives hardware volume keys
     * in the background, and when the screen is off Android drops volume keys unless STREAM_MUSIC
     * is active (musicOnly = true in PhoneWindowManager/MediaSessionService). Keeping a silent
     * zero-PCM AudioTrack on USAGE_MEDIA ensures screen-off volume presses reach AudioService,
     * where VOLUME_CHANGED_ACTION + polling + ContentObserver detect any drop immediately and
     * restore the lowered step.
     */
    private fun listenVolume() {
        if (!Prefs(this).opt("stop_volume")) return
        val am = getSystemService(AudioManager::class.java)
        val inCall = am.mode == AudioManager.MODE_IN_CALL || am.mode == AudioManager.MODE_IN_COMMUNICATION

        // Outside a call, Android drops screen-off volume keys unless STREAM_MUSIC is active.
        // During a call, avoid touching STREAM_MUSIC so call audio routing stays untouched.
        if (!inCall) {
            if (am.getStreamVolume(AudioManager.STREAM_MUSIC) == 0 && !am.isMusicActive) {
                try {
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, 1, 0)
                    if (am.getStreamVolume(AudioManager.STREAM_MUSIC) > 0) bumpedMusic = true
                } catch (_: Exception) {}
            }

            if (am.getStreamVolume(AudioManager.STREAM_MUSIC) > 0) {
                silentTrack = startSilentMusicTrack()
            }
        }

        session = MediaSession(this, "SahlAdhan").apply {
            setPlaybackToLocal(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            setCallback(object : MediaSession.Callback() {
                override fun onStop() { stopSelf() }
                override fun onPause() { stopSelf() }
            })
            setPlaybackState(
                PlaybackState.Builder()
                    .setActions(PlaybackState.ACTION_STOP or PlaybackState.ACTION_PAUSE)
                    .setState(PlaybackState.STATE_PLAYING, 0, 1f)
                    .build()
            )
            isActive = true
        }

        val streams = if (inCall) {
            intArrayOf(
                AudioManager.STREAM_VOICE_CALL,
                6, // STREAM_BLUETOOTH_SCO
                AudioManager.STREAM_ALARM,
                AudioManager.STREAM_MUSIC,
                AudioManager.STREAM_RING,
                AudioManager.STREAM_NOTIFICATION,
            )
        } else {
            intArrayOf(
                AudioManager.STREAM_ALARM,
                AudioManager.STREAM_MUSIC,
                AudioManager.STREAM_RING,
                AudioManager.STREAM_NOTIFICATION,
            )
        }
        val lastVol = IntArray(streams.size) { am.getStreamVolume(streams[it]) }
        var lastRinger = am.ringerMode

        fun stopByVolume(stream: Int = -1, restoreTo: Int = -1) {
            if (stopping) return
            stopping = true
            stopListeners()
            if (stream == AudioManager.STREAM_MUSIC && bumpedMusic) {
                bumpedMusic = false
                try { am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0) } catch (_: Exception) {}
            } else if (stream >= 0 && restoreTo >= 0) {
                try { am.setStreamVolume(stream, restoreTo, 0) } catch (_: Exception) {}
            }
            stopSelf()
        }

        fun checkVolumeDrop() {
            if (stopping) return
            for (i in streams.indices) {
                val s = streams[i]
                val cur = am.getStreamVolume(s)
                if (cur < lastVol[i]) {
                    stopByVolume(s, lastVol[i])
                    return
                }
                if (cur > lastVol[i]) lastVol[i] = cur
            }
            val ringer = am.ringerMode
            if (ringerRank(ringer) < ringerRank(lastRinger)) {
                stopByVolume()
                return
            }
            if (ringerRank(ringer) > ringerRank(lastRinger)) lastRinger = ringer
        }

        val filter = IntentFilter().apply {
            addAction(ACTION_VOLUME_CHANGED)
            addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
            addAction(ACTION_STREAM_MUTE_CHANGED)
        }
        val rx = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (stopping) return
                when (intent.action) {
                    ACTION_VOLUME_CHANGED -> {
                        val stream = intent.getIntExtra(EXTRA_VOLUME_STREAM_TYPE, -1)
                        val cur = intent.getIntExtra(EXTRA_VOLUME_STREAM_VALUE, -1)
                        val prev = intent.getIntExtra(EXTRA_PREV_VOLUME_STREAM_VALUE, -1)
                        if (stream in streams && cur >= 0 && prev >= 0 && cur < prev) {
                            stopByVolume(stream, prev)
                            return
                        }
                        checkVolumeDrop()
                    }
                    ACTION_STREAM_MUTE_CHANGED -> {
                        val stream = intent.getIntExtra(EXTRA_VOLUME_STREAM_TYPE, -1)
                        val muted = intent.getBooleanExtra(EXTRA_STREAM_VOLUME_MUTED, false)
                        if (stream in streams && muted) {
                            stopByVolume()
                            return
                        }
                        checkVolumeDrop()
                    }
                    AudioManager.RINGER_MODE_CHANGED_ACTION -> checkVolumeDrop()
                }
            }
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(rx, filter, RECEIVER_EXPORTED)
        else @Suppress("UnspecifiedRegisterReceiverFlag") registerReceiver(rx, filter)
        volumeReceiver = rx

        // Polling fallback for OEM ROMs that restrict hidden volume broadcasts
        val poll = object : Runnable {
            override fun run() {
                if (stopping) return
                checkVolumeDrop()
                if (!stopping) handler.postDelayed(this, 150L)
            }
        }
        volumePoll = poll
        handler.postDelayed(poll, 150L)

        // Extra backup via Settings.System observer
        volumeObserver = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) { checkVolumeDrop() }
        }
        contentResolver.registerContentObserver(Settings.System.CONTENT_URI, true, volumeObserver!!)
    }

    /** Turn the phone face down (screen on the table) for about a second → stop */
    private fun listenFaceDown() {
        if (!Prefs(this).opt("stop_flip")) return
        faceUpSeen = false
        faceDownSince = 0L
        val sm = getSystemService(SensorManager::class.java)
        val acc = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        sensors = sm
        sm.registerListener(this, acc, SensorManager.SENSOR_DELAY_NORMAL)
    }

    override fun onSensorChanged(e: SensorEvent) {
        val z = e.values[2]
        if (z > -4.0f) { faceUpSeen = true; faceDownSince = 0L; return }   // upright, at ear, or face up (not already face down)
        if (faceUpSeen && z < -8.5f) {
            if (faceDownSince == 0L) faceDownSince = SystemClock.elapsedRealtime()
            else if (SystemClock.elapsedRealtime() - faceDownSince > 800) stopSelf()
        } else faceDownSince = 0L
    }
    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    private fun stopListeners() {
        volumePoll?.let { handler.removeCallbacks(it) }; volumePoll = null
        volumeReceiver?.let { try { unregisterReceiver(it) } catch (_: Exception) {} }; volumeReceiver = null
        volumeObserver?.let { try { contentResolver.unregisterContentObserver(it) } catch (_: Exception) {} }; volumeObserver = null
        sensors?.unregisterListener(this); sensors = null
        session?.let { try { it.isActive = false; it.release() } catch (_: Exception) {} }; session = null
        silentTrack?.let {
            try { it.stop() } catch (_: Exception) {}
            try { it.release() } catch (_: Exception) {}
        }
        silentTrack = null
    }

    private fun restoreBumpedMusicIfNeeded() {
        if (!bumpedMusic) return
        bumpedMusic = false
        try {
            val am = getSystemService(AudioManager::class.java)
            if (am.getStreamVolume(AudioManager.STREAM_MUSIC) == 1) {
                am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
            }
        } catch (_: Exception) {}
    }

    companion object {
        const val ACTION_STOP = "com.sahl.adhan.STOP"
        private const val NOTIF_ID = 77
        private const val ACTION_VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
        private const val ACTION_STREAM_MUTE_CHANGED = "android.media.STREAM_MUTE_CHANGED_ACTION"
        private const val EXTRA_VOLUME_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE"
        private const val EXTRA_VOLUME_STREAM_VALUE = "android.media.EXTRA_VOLUME_STREAM_VALUE"
        private const val EXTRA_PREV_VOLUME_STREAM_VALUE = "android.media.EXTRA_PREV_VOLUME_STREAM_VALUE"
        private const val EXTRA_STREAM_VOLUME_MUTED = "android.media.EXTRA_STREAM_VOLUME_MUTED"

        @Volatile
        private var active: AdhanService? = null

        fun isPlaying(): Boolean = active != null

        fun handleVolumeDown(ctx: Context): Boolean {
            val svc = active ?: return false
            if (!Prefs(ctx).opt("stop_volume")) return false
            svc.stopSelf()
            return true
        }

        fun stopNow(ctx: Context) {
            active?.stopSelf()
            try { ctx.stopService(Intent(ctx, AdhanService::class.java)) } catch (_: Exception) {}
            try { ctx.getSystemService(android.app.NotificationManager::class.java)?.cancel(NOTIF_ID) } catch (_: Exception) {}
        }

        fun start(ctx: Context, prayer: Int, sound: String? = null): Boolean = try {
            ctx.startForegroundService(Intent(ctx, AdhanService::class.java)
                .putExtra(Scheduler.EXTRA_PRAYER, prayer).putExtra("sound", sound))
            true
        } catch (e: Exception) { false }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startPlayback(
        soundKey: String,
        prayer: Int,
        attr: AudioAttributes,
        useFade: Boolean,
        allowFallback: Boolean,
    ): Boolean {
        player?.let { try { it.release() } catch (_: Exception) {} }
        player = null
        return try {
            val mp = MediaPlayer().apply {
                setAudioAttributes(attr)
                setDataSource(this@AdhanService, Sounds.uri(this@AdhanService, soundKey))
                setOnCompletionListener { stopSelf() }
                setOnErrorListener { _, _, _ ->
                    handlePlaybackFailure(soundKey, prayer, attr, useFade, allowFallback)
                    true
                }
                prepare()
                if (useFade) setVolume(0.05f, 0.05f)
                start()
            }
            player = mp
            true
        } catch (_: Exception) {
            handlePlaybackFailure(soundKey, prayer, attr, useFade, allowFallback)
        }
    }

    private fun handlePlaybackFailure(
        failedKey: String,
        prayer: Int,
        attr: AudioAttributes,
        useFade: Boolean,
        allowFallback: Boolean,
    ): Boolean {
        player?.let { try { it.release() } catch (_: Exception) {} }
        player = null
        if (allowFallback && failedKey != "adhan_beautiful") {
            if (startPlayback("adhan_beautiful", prayer, attr, useFade, allowFallback = false)) {
                return true
            }
        }
        // Final fallback: post short alert notification so prayer is never missed silently, then stop FGS.
        try {
            AlarmReceiver.shortAlert(this, prayer, "chime_soft")
        } catch (_: Exception) {}
        stopSelf()
        return false
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopSelf(); return START_NOT_STICKY }
        Scheduler.ensureChannels(this)
        val prayer = intent?.getIntExtra(Scheduler.EXTRA_PRAYER, -1) ?: -1
        val c = localized()
        val stop = PendingIntent.getBroadcast(
            this, 9,
            Intent(this, AlarmReceiver::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val postSalah = PendingIntent.getActivity(
            this, 12,
            Intent(this, MainActivity::class.java).putExtra("open_tab", 1).putExtra("open_adhkar", "post_salah"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val presentation = AlarmReceiver.alertPresentation(this, prayer)
        fun buildAdhanNotif(decorated: Boolean): Notification {
            val b = Notification.Builder(this, "adhan_playing")
            if (decorated) {
                SahlNotif.applyAmberCard(this, b, presentation)
            } else {
                SahlNotif.apply(this, b)
                    .setContentTitle(presentation.fallbackTitle)
                    .setContentText(presentation.subtitle)
            }
            return b.setCategory(Notification.CATEGORY_ALARM)
                .setContentIntent(open)
                .setDeleteIntent(stop)
                .addAction(Notification.Action.Builder(null, c.getString(R.string.stop_adhan), stop).build())
                .addAction(Notification.Action.Builder(null, c.getString(R.string.post_salah_adhkar), postSalah).build())
                .build()
        }
        val n = runCatching { buildAdhanNotif(true) }.getOrElse { buildAdhanNotif(false) }
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        else startForeground(NOTIF_ID, n)
        AlarmReceiver.cleanupOnAdhan(this, prayer)
        if (CarNotifications.isEligibleAlertPrayer(prayer) &&
            CarNotifications.shouldUseCarMessagingStyle(Prefs(this).androidAutoAlerts, CarConnectionDetector.isCarConnected(this))
        ) {
            CarNotifications.postAlert(this, prayer, AlarmReceiver.notificationId(prayer), AlarmReceiver.alertTimeoutMs(this, prayer))
        }

        if (AlarmReceiver.isMutedByRinger(this)) {
            AlarmReceiver.silentNotify(this, prayer)
            stopSelf()
            return START_NOT_STICKY
        }

        stopListeners()
        restoreBumpedMusicIfNeeded()
        stopping = false
        if (wakeLock == null) {
            wakeLock = try {
                getSystemService(PowerManager::class.java)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SahlAdhan:play")
                    .apply { setReferenceCounted(false); acquire(5 * 60_000L) }
            } catch (_: Exception) { null }
        } else {
            try { wakeLock?.acquire(5 * 60_000L) } catch (_: Exception) {}
        }

        val prefs = Prefs(this)
        val am = getSystemService(AudioManager::class.java)
        val attr = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()

        // Request transient audio focus; stop Adhan cleanly on incoming calls / permanent or transient focus loss
        focusRequest?.let { try { am.abandonAudioFocusRequest(it) } catch (_: Exception) {} }
        focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(attr)
            .setOnAudioFocusChangeListener({ focusChange ->
                if (focusChange == AudioManager.AUDIOFOCUS_LOSS ||
                    focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                ) {
                    stopSelf()
                }
            }, handler)
            .build().also {
                try { am.requestAudioFocus(it) } catch (_: Exception) {}
            }

        // Optional dedicated Adhan volume (restored on destroy)
        if (prefs.opt("custom_vol")) {
            try {
                if (savedAlarmVol < 0) savedAlarmVol = am.getStreamVolume(AudioManager.STREAM_ALARM)
                val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_ALARM)
                val targetVol = (maxVol * prefs.adhanVolPct / 100f).toInt().coerceIn(1, maxVol)
                am.setStreamVolume(AudioManager.STREAM_ALARM, targetVol, 0)
            } catch (_: Exception) {}
        }

        fadeRunnable?.let { handler.removeCallbacks(it) }; fadeRunnable = null
        val useFade = prefs.opt("fade_in")
        val soundKey = intent?.getStringExtra("sound") ?: prefs.fullSound
        if (startPlayback(soundKey, prayer, attr, useFade, allowFallback = true)) {
            if (useFade) {
                var step = 0
                val steps = 40
                val fade = object : Runnable {
                    override fun run() {
                        if (stopping) return
                        step++
                        val v = (0.05f + 0.95f * (step.toFloat() / steps)).coerceAtMost(1f)
                        try { player?.setVolume(v, v) } catch (_: Exception) {}
                        if (step < steps) handler.postDelayed(this, 200L)
                    }
                }
                fadeRunnable = fade
                handler.postDelayed(fade, 200L)
            }
            active = this
            maxPlayWatchdog?.let { handler.removeCallbacks(it) }
            maxPlayWatchdog = Runnable { stopSelf() }.also { handler.postDelayed(it, 5 * 60_000L) }
            listenVolume()
            listenFaceDown()
        }
        return START_NOT_STICKY
    }

    private fun releaseResources() {
        stopping = true
        fadeRunnable?.let { handler.removeCallbacks(it) }; fadeRunnable = null
        maxPlayWatchdog?.let { handler.removeCallbacks(it) }; maxPlayWatchdog = null
        if (active === this) active = null
        player?.let {
            try { if (it.isPlaying) it.stop() } catch (_: Exception) {}
            try { it.release() } catch (_: Exception) {}
        }
        player = null
        stopListeners()
        restoreBumpedMusicIfNeeded()
        if (savedAlarmVol >= 0) {
            try {
                getSystemService(AudioManager::class.java).setStreamVolume(AudioManager.STREAM_ALARM, savedAlarmVol, 0)
            } catch (_: Exception) {}
            savedAlarmVol = -1
        }
        focusRequest?.let {
            try { getSystemService(AudioManager::class.java).abandonAudioFocusRequest(it) } catch (_: Exception) {}
        }
        focusRequest = null
        wakeLock?.let { if (it.isHeld) try { it.release() } catch (_: Exception) {} }; wakeLock = null
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        releaseResources()
        stopSelf(startId)
    }

    override fun onDestroy() {
        releaseResources()
        super.onDestroy()
    }
}
