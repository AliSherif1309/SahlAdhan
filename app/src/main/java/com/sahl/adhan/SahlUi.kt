package com.sahl.adhan

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Shared pure-platform Android UI kit for Sahl Adhan.
 * Zero AndroidX/Material/Compose dependencies; preserves Thmanyah typography everywhere.
 */
object SahlUi {
    @Volatile
    private var cachedFont: Typeface? = null

    fun dp(ctx: Context, value: Float): Int = (value * ctx.resources.displayMetrics.density).toInt()
    fun dpf(ctx: Context, value: Float): Float = value * ctx.resources.displayMetrics.density

    fun isNight(ctx: Context): Boolean =
        (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    fun font(ctx: Context): Typeface {
        cachedFont?.let { return it }
        val loaded = runCatching {
            ctx.resources.getFont(R.font.thmanyah)
        }.getOrNull() ?: Typeface.DEFAULT
        cachedFont = loaded
        return loaded
    }

    fun applyFont(tv: TextView, bold: Boolean = false) {
        runCatching {
            val base = font(tv.context)
            tv.typeface = Typeface.create(base, if (bold) Typeface.BOLD else Typeface.NORMAL)
        }
    }

    /**
     * Aligns system bar icon contrast with the actual surface behind the status/navigation bars.
     * MUST be called AFTER setContentView() so DecorView is installed.
     * - API 35+: edge-to-edge transparent bars over R.color.bg / R.color.card -> light appearance in light mode, dark in night mode.
     * - API 30-34: solid R.color.emerald_dark status bar -> always white status bar icons (APPEARANCE_LIGHT_STATUS_BARS = 0).
     */
    fun applySystemBarAppearance(activity: Activity) {
        runCatching {
            val window = activity.window ?: return
            val decor = window.decorView ?: return
            val night = isNight(activity)
            if (Build.VERSION.SDK_INT >= 30) {
                val ctrl = decor.windowInsetsController ?: window.insetsController ?: return
                val statusMask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                val navMask = WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                val lightStatus = Build.VERSION.SDK_INT >= 35 && !night
                ctrl.setSystemBarsAppearance(if (lightStatus) statusMask else 0, statusMask)
                ctrl.setSystemBarsAppearance(if (!night) navMask else 0, navMask)
            } else {
                @Suppress("DEPRECATION")
                val flags = decor.systemUiVisibility and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
                @Suppress("DEPRECATION")
                decor.systemUiVisibility = flags
            }
        }
    }

    /** Isolated API 33+ back callback registration so Activity classes never reference OnBackInvokedCallback on API 26-32. */
    fun registerBackCallback(activity: Activity, onBack: () -> Unit): Any? {
        if (Build.VERSION.SDK_INT < 33) return null
        return runCatching { BackApi33.register(activity, onBack) }.getOrNull()
    }

    fun unregisterBackCallback(activity: Activity, token: Any?) {
        if (Build.VERSION.SDK_INT < 33 || token == null) return
        runCatching { BackApi33.unregister(activity, token) }
    }

    private object BackApi33 {
        @android.annotation.SuppressLint("NewApi")
        fun register(activity: Activity, onBack: () -> Unit): Any {
            val cb = android.window.OnBackInvokedCallback { onBack() }
            activity.onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                cb,
            )
            return cb
        }

        @android.annotation.SuppressLint("NewApi")
        fun unregister(activity: Activity, token: Any) {
            (token as? android.window.OnBackInvokedCallback)?.let {
                activity.onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it)
            }
        }
    }

    fun text(ctx: Context, s: String, sizeSp: Float, color: Int, bold: Boolean = false): TextView =
        TextView(ctx).apply {
            text = s
            textSize = sizeSp
            setTextColor(color)
            applyFont(this, bold)
        }

    fun iconView(ctx: Context, resId: Int, sizeDp: Int = 20, tint: Int? = null): ImageView =
        ImageView(ctx).apply {
            setImageResource(resId)
            scaleType = ImageView.ScaleType.FIT_CENTER
            if (tint != null) imageTintList = ColorStateList.valueOf(tint)
            layoutParams = LinearLayout.LayoutParams(dp(ctx, sizeDp.toFloat()), dp(ctx, sizeDp.toFloat()))
        }

    fun rippleSurface(
        bgColor: Int,
        rippleColor: Int,
        cornerRadiusPx: Float,
        strokeColor: Int = 0,
        strokeWidthPx: Int = 0,
    ): RippleDrawable {
        val content = GradientDrawable().apply {
            setColor(bgColor)
            cornerRadius = cornerRadiusPx
            if (strokeWidthPx > 0) setStroke(strokeWidthPx, strokeColor)
        }
        val mask = GradientDrawable().apply {
            setColor(Color.WHITE)
            cornerRadius = cornerRadiusPx
        }
        return RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask)
    }

    /**
     * Styled Sahl pill button with optional leading or trailing vector icon and Thmanyah typography.
     */
    fun pillButton(
        ctx: Context,
        label: String,
        iconRes: Int = 0,
        iconAfter: Boolean = false,
        primary: Boolean = false,
        outlined: Boolean = false,
        compact: Boolean = false,
        onClick: (() -> Unit)? = null,
    ): LinearLayout {
        val night = isNight(ctx)
        val emerald = ctx.getColor(R.color.emerald)
        val gold = ctx.getColor(R.color.gold)
        val bgColor = when {
            primary -> emerald
            outlined -> ctx.getColor(R.color.card)
            else -> if (night) 0x261E8A70 else 0x160B5D4B
        }
        val textColor = when {
            primary -> Color.WHITE
            outlined -> emerald
            else -> emerald
        }
        val strokeColor = when {
            outlined -> if (night) 0x55E2C25B else 0x55D4AF37
            primary -> 0
            else -> if (night) 0x331E8A70 else 0x220B5D4B
        }
        val rippleColor = if (primary) 0x33FFFFFF else 0x220B5D4B
        val hPad = dp(ctx, if (compact) 10f else 14f)
        val vPad = dp(ctx, if (compact) 8f else 10f)

        val btn = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            minimumHeight = dp(ctx, if (compact) 38f else 44f)
            setPadding(hPad, vPad, hPad, vPad)
            background = rippleSurface(
                bgColor = bgColor,
                rippleColor = rippleColor,
                cornerRadiusPx = dpf(ctx, 14f),
                strokeColor = strokeColor,
                strokeWidthPx = if (strokeColor != 0) dp(ctx, 1f).coerceAtLeast(1) else 0,
            )
            if (onClick != null) setOnClickListener { onClick() }
        }

        val iconView = if (iconRes != 0) {
            iconView(ctx, iconRes, if (compact) 16 else 18, if (outlined && iconRes == R.drawable.ic_ruqyah) gold else textColor).apply {
                layoutParams = LinearLayout.LayoutParams(
                    dp(ctx, if (compact) 16f else 18f),
                    dp(ctx, if (compact) 16f else 18f),
                ).apply {
                    if (iconAfter) marginStart = dp(ctx, 6f) else marginEnd = dp(ctx, 6f)
                }
            }
        } else null

        val tv = text(ctx, label, if (compact) 13f else 14f, textColor, true).apply {
            gravity = Gravity.CENTER
            maxLines = 2
            tag = "label"
        }

        if (iconView != null && !iconAfter) btn.addView(iconView)
        btn.addView(tv)
        if (iconView != null && iconAfter) btn.addView(iconView)
        return btn
    }

    fun setPillButtonText(btn: LinearLayout, label: String) {
        (btn.findViewWithTag<TextView>("label"))?.text = label
    }

    /** Restyles an existing pillButton between primary (active) and subtle (inactive) states. */
    fun stylePillButton(btn: LinearLayout, primary: Boolean) {
        val ctx = btn.context
        val night = isNight(ctx)
        val emerald = ctx.getColor(R.color.emerald)
        val bgColor = if (primary) emerald else if (night) 0x261E8A70 else 0x160B5D4B
        val textColor = if (primary) Color.WHITE else emerald
        val strokeColor = if (primary) 0 else if (night) 0x331E8A70 else 0x220B5D4B
        val rippleColor = if (primary) 0x33FFFFFF else 0x220B5D4B
        btn.background = rippleSurface(
            bgColor = bgColor,
            rippleColor = rippleColor,
            cornerRadiusPx = dpf(ctx, 14f),
            strokeColor = strokeColor,
            strokeWidthPx = if (strokeColor != 0) dp(ctx, 1f).coerceAtLeast(1) else 0,
        )
        btn.findViewWithTag<TextView>("label")?.setTextColor(textColor)
    }

    /** Compact square/rounded icon-only button with ripple feedback and contentDescription. */
    fun iconButton(
        ctx: Context,
        iconRes: Int,
        contentDesc: String,
        tint: Int = ctx.getColor(R.color.emerald),
        bgColor: Int = if (isNight(ctx)) 0x261E8A70 else 0x160B5D4B,
        onClick: () -> Unit,
    ): FrameLayout = FrameLayout(ctx).apply {
        contentDescription = contentDesc
        isClickable = true
        isFocusable = true
        minimumWidth = dp(ctx, 42f)
        minimumHeight = dp(ctx, 42f)
        background = rippleSurface(
            bgColor = bgColor,
            rippleColor = 0x220B5D4B,
            cornerRadiusPx = dpf(ctx, 12f),
        )
        addView(
            iconView(ctx, iconRes, 20, tint),
            FrameLayout.LayoutParams(dp(ctx, 20f), dp(ctx, 20f), Gravity.CENTER),
        )
        setOnClickListener { onClick() }
    }

    /**
     * Single-line unclipped status pill helper (WRAP_CONTENT width, maxLines=1, ellipsize=null)
     * designed to pair alongside a LayoutParams(0, WRAP_CONTENT, 1f) text column.
     */
    fun statusPill(
        ctx: Context,
        label: String,
        bgColor: Int,
        textColor: Int,
        iconRes: Int = 0,
    ): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(ctx, 10f), dp(ctx, 5f), dp(ctx, 10f), dp(ctx, 5f))
        background = GradientDrawable().apply {
            setColor(bgColor)
            cornerRadius = dpf(ctx, 999f)
        }
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        if (iconRes != 0) {
            addView(
                iconView(ctx, iconRes, 14, textColor).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(ctx, 14f), dp(ctx, 14f)).apply {
                        marginEnd = dp(ctx, 5f)
                    }
                },
            )
        }
        addView(
            text(ctx, label, 12f, textColor, true).apply {
                isSingleLine = true
                maxLines = 1
                ellipsize = null
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
    }

    /**
     * Custom animated emerald/gold pill toggle row.
     */
    class SahlToggleRow(
        ctx: Context,
        label: String,
        checked: Boolean,
        textSizeSp: Float = 14.5f,
        subtitle: String? = null,
        onToggle: (Boolean) -> Unit,
    ) : LinearLayout(ctx) {
        private val pill: SahlPillToggle
        private var state: Boolean = checked

        var isChecked: Boolean
            get() = state
            set(value) {
                if (state != value) {
                    state = value
                    pill.setProgress(if (value) 1f else 0f, animate = false)
                }
            }

        init {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            minimumHeight = dp(ctx, 46f)
            setPadding(dp(ctx, 4f), dp(ctx, 8f), dp(ctx, 4f), dp(ctx, 8f))
            background = rippleSurface(
                bgColor = Color.TRANSPARENT,
                rippleColor = if (isNight(ctx)) 0x1FFFFFFF else 0x140B5D4B,
                cornerRadiusPx = dpf(ctx, 12f),
            )

            val labelView: View = if (subtitle.isNullOrBlank()) {
                text(ctx, label, textSizeSp, ctx.getColor(R.color.text), false)
            } else {
                LinearLayout(ctx).apply {
                    orientation = VERTICAL
                    addView(text(ctx, label, textSizeSp, ctx.getColor(R.color.text), false))
                    addView(
                        text(ctx, subtitle, 12f, ctx.getColor(R.color.sub), false).apply {
                            setPadding(0, dp(ctx, 2f), 0, 0)
                            setLineSpacing(0f, 1.2f)
                        },
                    )
                }
            }
            labelView.layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(ctx, 12f)
            }
            pill = SahlPillToggle(ctx, checked)
            addView(labelView)
            addView(pill, LayoutParams(dp(ctx, 48f), dp(ctx, 28f)))

            setOnClickListener {
                state = !state
                pill.setProgress(if (state) 1f else 0f, animate = true)
                onToggle(state)
            }
        }
    }

    private class SahlPillToggle(ctx: Context, initialChecked: Boolean) : View(ctx) {
        private val night = isNight(ctx)
        private val onTrackColor = ctx.getColor(R.color.emerald)
        private val offTrackColor = if (night) 0xFF2B3A35.toInt() else 0xFFD5DCD9.toInt()
        private val goldStrokeColor = ctx.getColor(R.color.gold)
        private val thumbColor = Color.WHITE
        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dpf(ctx, 1.3f)
        }
        private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = thumbColor }
        private val rect = RectF()
        private var progress = if (initialChecked) 1f else 0f
        private var animator: ValueAnimator? = null

        fun setProgress(target: Float, animate: Boolean) {
            animator?.cancel()
            if (!animate) {
                progress = target
                invalidate()
                return
            }
            animator = ValueAnimator.ofFloat(progress, target).apply {
                duration = 170L
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    progress = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        private fun blend(a: Int, b: Int, t: Float): Int {
            val inv = 1f - t
            val r = (Color.red(a) * inv + Color.red(b) * t).toInt()
            val g = (Color.green(a) * inv + Color.green(b) * t).toInt()
            val bl = (Color.blue(a) * inv + Color.blue(b) * t).toInt()
            val al = (Color.alpha(a) * inv + Color.alpha(b) * t).toInt()
            return Color.argb(al, r, g, bl)
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val r = h / 2f
            val inset = dpf(context, 1f)
            rect.set(inset, inset, w - inset, h - inset)

            trackPaint.color = blend(offTrackColor, onTrackColor, progress)
            canvas.drawRoundRect(rect, r, r, trackPaint)

            if (progress > 0.05f) {
                val alpha = (progress * 180f).toInt().coerceIn(0, 255)
                strokePaint.color = Color.argb(alpha, Color.red(goldStrokeColor), Color.green(goldStrokeColor), Color.blue(goldStrokeColor))
                canvas.drawRoundRect(rect, r, r, strokePaint)
            }

            val pad = dpf(context, 3.5f)
            val thumbR = (h / 2f) - pad
            val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
            val effective = if (rtl) 1f - progress else progress
            val cx = pad + thumbR + effective * (w - 2f * (pad + thumbR))
            canvas.drawCircle(cx, h / 2f, thumbR, thumbPaint)
        }
    }

    /**
     * Pure-platform Sahl rounded dialog with ScrollView body, navigationBars() inset padding,
     * and emerald primary / subtle secondary pill buttons.
     */
    fun sahlDialog(
        ctx: Context,
        title: String,
        message: String? = null,
        bodyView: View? = null,
        positiveLabel: String? = null,
        negativeLabel: String? = null,
        onPositive: ((Dialog) -> Unit)? = null,
        onNegative: ((Dialog) -> Unit)? = null,
    ): Dialog {
        val dlg = Dialog(ctx)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val night = isNight(ctx)

        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 20f), dp(ctx, 20f), dp(ctx, 20f), dp(ctx, 18f))
            background = GradientDrawable().apply {
                setColor(ctx.getColor(R.color.card))
                cornerRadius = dpf(ctx, 24f)
                setStroke(dp(ctx, 1f).coerceAtLeast(1), if (night) 0x33E2C25B else 0x33D4AF37)
            }
        }

        card.addView(
            text(ctx, title, 18f, ctx.getColor(R.color.emerald), true).apply {
                setPadding(0, 0, 0, dp(ctx, 10f))
            },
        )

        val contentBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        if (!message.isNullOrBlank()) {
            contentBox.addView(
                text(ctx, message, 14f, ctx.getColor(R.color.text), false).apply {
                    setLineSpacing(0f, 1.35f)
                },
            )
        }
        if (bodyView != null) {
            if (!message.isNullOrBlank()) {
                bodyView.setPadding(bodyView.paddingLeft, bodyView.paddingTop + dp(ctx, 8f), bodyView.paddingRight, bodyView.paddingBottom)
            }
            contentBox.addView(bodyView)
        }

        val scroll = ScrollView(ctx).apply {
            clipToPadding = false
            addView(contentBox)
        }
        card.addView(
            scroll,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f),
        )

        if (positiveLabel != null || negativeLabel != null) {
            val actions = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(ctx, 16f) }
            }
            if (negativeLabel != null) {
                actions.addView(
                    pillButton(ctx, negativeLabel, primary = false, compact = false) {
                        onNegative?.invoke(dlg)
                        dlg.dismiss()
                    },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        marginEnd = dp(ctx, 10f)
                    },
                )
            }
            if (positiveLabel != null) {
                actions.addView(
                    pillButton(ctx, positiveLabel, primary = true, compact = false) {
                        onPositive?.invoke(dlg)
                        dlg.dismiss()
                    },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
                )
            }
            card.addView(actions)
        }

        val wrapper = FrameLayout(ctx).apply {
            val basePad = dp(ctx, 20f)
            setPadding(basePad, basePad, basePad, basePad)
            addView(card, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            setOnApplyWindowInsetsListener { v, insets ->
                val (l, t, r, b) = safeOverlayInsets(insets)
                v.setPadding(basePad + l, basePad + t, basePad + r, basePad + b)
                insets
            }
        }

        dlg.setContentView(wrapper)
        dlg.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        dlg.show()
        return dlg
    }

    /**
     * Pure-platform Sahl bottom sheet with drag handle, top-rounded corners,
     * ScrollView-wrapped body, and navigationBars() inset padding.
     */
    fun sahlBottomSheet(
        ctx: Context,
        title: String,
        bodyView: View,
        negativeLabel: String? = null,
    ): Dialog {
        val dlg = Dialog(ctx)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val night = isNight(ctx)

        val baseBottom = dp(ctx, 20f)
        val sheet = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 20f), dp(ctx, 12f), dp(ctx, 20f), baseBottom)
            background = GradientDrawable().apply {
                setColor(ctx.getColor(R.color.card))
                val r = dpf(ctx, 24f)
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                setStroke(dp(ctx, 1f).coerceAtLeast(1), if (night) 0x33E2C25B else 0x33D4AF37)
            }
        }

        // Drag handle
        val handle = View(ctx).apply {
            background = GradientDrawable().apply {
                setColor(if (night) 0x44FFFFFF else 0x331B2A26)
                cornerRadius = dpf(ctx, 999f)
            }
        }
        sheet.addView(
            handle,
            LinearLayout.LayoutParams(dp(ctx, 40f), dp(ctx, 4f)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(ctx, 12f)
            },
        )

        sheet.addView(
            text(ctx, title, 18f, ctx.getColor(R.color.emerald), true).apply {
                setPadding(0, 0, 0, dp(ctx, 12f))
            },
        )

        val scroll = ScrollView(ctx).apply {
            clipToPadding = false
            addView(bodyView)
        }
        sheet.addView(
            scroll,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f),
        )

        if (negativeLabel != null) {
            sheet.addView(
                pillButton(ctx, negativeLabel, primary = false) { dlg.dismiss() },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(ctx, 12f)
                },
            )
        }

        sheet.setOnApplyWindowInsetsListener { v, insets ->
            val (l, _, r, b) = safeOverlayInsets(insets)
            v.setPadding(dp(ctx, 20f) + l, dp(ctx, 12f), dp(ctx, 20f) + r, baseBottom + b)
            insets
        }

        dlg.setContentView(sheet)
        dlg.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setGravity(Gravity.BOTTOM)
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        dlg.show()
        return dlg
    }

    private fun safeOverlayInsets(insets: WindowInsets): IntArray =
        if (Build.VERSION.SDK_INT >= 30) {
            val sys = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val imeBottom = insets.getInsets(WindowInsets.Type.ime()).bottom
            intArrayOf(sys.left, sys.top, sys.right, maxOf(sys.bottom, imeBottom))
        } else {
            @Suppress("DEPRECATION")
            intArrayOf(
                insets.systemWindowInsetLeft,
                insets.systemWindowInsetTop,
                insets.systemWindowInsetRight,
                insets.systemWindowInsetBottom,
            )
        }
}
