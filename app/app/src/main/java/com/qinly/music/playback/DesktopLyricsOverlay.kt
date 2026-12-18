package com.qinly.music.playback

import android.animation.ValueAnimator
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Typeface
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.DisplayMetrics
import android.util.Log
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.TextView
import com.qinly.music.data.AppPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.roundToInt

/** 桌面歌词字色预设：无胶囊底直出，搭配柔和深色轮廓描边在浅/深/彩色界面均保持高辨识度。 */
enum class DesktopLyricColor(val id: String, val textArgb: Int, val strokeArgb: Int) {
    Purple("purple", 0xFFE8C8FF.toInt(), 0xCC180B24.toInt()),
    White("white", 0xFFFFFFFF.toInt(), 0xCC121118.toInt()),
    Mint("mint", 0xFF6EF0BD.toInt(), 0xCC091E16.toInt()),
    Amber("amber", 0xFFFFE24A.toInt(), 0xCC241904.toInt()),
    Sky("sky", 0xFF7AD8FF.toInt(), 0xCC0A1B27.toInt());

    companion object {
        fun fromId(raw: String?): DesktopLyricColor =
            entries.firstOrNull { it.id == raw } ?: Purple
    }
}

internal data class OverlayInk(
    val text: Int,
    val edge: Int,
    val outlined: Boolean = true,
)

/** 纯净无底单行歌词视图：通过圆角细描边与轻柔投影保障任意浅/深/彩色界面清晰可读，不叠加底框。 */
private class LyricText(context: Context) : TextView(context) {
    private var outline: PorterDuffColorFilter? = null
    internal var appliedInk: OverlayInk? = null
        private set

    fun applyInk(ink: OverlayInk) {
        appliedInk = ink
        background = null
        setPadding(0, 0, 0, 0)
        setTextColor(ink.text)
        outline = if (ink.outlined) PorterDuffColorFilter(ink.edge, PorterDuff.Mode.SRC_IN) else null
        setShadowLayer(3f, 0f, 1.2f, 0x7A000000)
        requestLayout()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val filter = outline
        if (filter != null) {
            val brush = paint
            val oldStyle = brush.style
            val oldJoin = brush.strokeJoin
            val oldWidth = brush.strokeWidth
            val oldFilter = brush.colorFilter
            try {
                brush.style = Paint.Style.STROKE
                brush.strokeJoin = Paint.Join.ROUND
                brush.strokeWidth = (textSize * 0.14f).coerceAtLeast(2.2f)
                brush.colorFilter = filter
                super.onDraw(canvas)
            } finally {
                brush.colorFilter = oldFilter
                brush.strokeWidth = oldWidth
                brush.strokeJoin = oldJoin
                brush.style = oldStyle
            }
        }
        super.onDraw(canvas)
    }
}

/** 桌面歌词窗口位置与尺寸规格（供纯算法与单测验证）。 */
internal data class OverlayLayoutSpec(
    val anchorY: Int,
    val widthPx: Int,
    val textSizeDp: Float,
)

/**
 * 跨机型兼容的桌面单行歌词悬浮窗管理器。
 *
 * - API 30+ 使用 `DisplayManager` + `createWindowContext(TYPE_APPLICATION_OVERLAY)` 获取合法 UI 窗口上下文，
 *   根治 vivo OriginOS / 三星 OneUI / HyperOS 等机型上用 ApplicationContext 创建窗口静默失败的问题；
 * - 纯净无胶囊底单行歌词 + 柔和描边与 5 色预设，改色直通状态立即可见；
 * - 全穿透触摸，只要青律在前台（startedActivities > 0）立即移除并严禁挂载；
 *   离开青律切到桌面或其他应用且播放中才展示，锁屏、暂停、撤权或关开关时立即移除。
 */
internal object DesktopLyricsOverlay {

    private const val TAG = "DesktopLyricsOverlay"
    private const val FADE_MS = 160L
    private const val HORIZONTAL_MARGIN_DP = 44f
    private const val MIN_WIDTH_DP = 140f
    private const val CUTOUT_GAP_DP = 2f
    private const val BASE_TEXT_DP = 12.5f
    private const val MIN_TEXT_DP = 11.5f
    private const val MAX_TEXT_DP = 14.5f

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val _visible = MutableStateFlow(false)

    @Volatile private var startedActivities = 0
    private val _fullLyricsSuppressed = MutableStateFlow(false)
    private val _keyguardLocked = MutableStateFlow(false)

    private var appContext: Context? = null
    private var windowContext: Context? = null
    private var windowManager: WindowManager? = null
    private var overlayView: LyricText? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var screenReceiver: BroadcastReceiver? = null

    private var enabled: Boolean = false
    private var isPlaying: Boolean = false
    private var currentLine: String? = null
    private var lyricColor: DesktopLyricColor = DesktopLyricColor.Purple
    private var ink = resolveInk(color = lyricColor)

    internal fun resolveInk(
        inApp: Boolean = false,
        dark: Boolean = false,
        color: DesktopLyricColor = DesktopLyricColor.Purple,
    ): OverlayInk = OverlayInk(
        text = color.textArgb,
        edge = color.strokeArgb,
        outlined = true,
    )

    /** 根据屏幕宽度、前置挖孔底部、状态栏高度与字体缩放，计算零遮挡定位与钳位字号。 */
    internal fun computeOverlayLayout(
        screenWidthPx: Int,
        cutoutBottomPx: Int,
        statusBarTopPx: Int,
        density: Float,
        fontScale: Float,
    ): OverlayLayoutSpec {
        val safeDensity = density.coerceAtLeast(0.75f)
        val safeFontScale = fontScale.coerceAtLeast(0.5f)
        val gapPx = (CUTOUT_GAP_DP * safeDensity).roundToInt()
        val anchorY = maxOf(cutoutBottomPx.coerceAtLeast(0), statusBarTopPx.coerceAtLeast(0)) + gapPx
        val sideMarginPx = (HORIZONTAL_MARGIN_DP * safeDensity).roundToInt()
        val minWidthPx = (MIN_WIDTH_DP * safeDensity).roundToInt()
        val widthPx = (screenWidthPx - sideMarginPx * 2).coerceIn(minWidthPx, screenWidthPx.coerceAtLeast(minWidthPx))
        val textSizeDp = (BASE_TEXT_DP * safeFontScale).coerceIn(MIN_TEXT_DP, MAX_TEXT_DP)
        return OverlayLayoutSpec(
            anchorY = anchorY,
            widthPx = widthPx,
            textSizeDp = textSizeDp,
        )
    }

    /**
     * 桌面歌词显隐状态机：
     * - 仅在青律应用外展示系统悬浮窗（只要青律在前台就绝不显示）；
     * - 同时要求开关开启、已授悬浮窗权限、正在播放、未锁屏、非空歌词。
     */
    internal fun shouldShowDesktopLyrics(
        enabled: Boolean,
        hasPermission: Boolean,
        isPlaying: Boolean,
        isKeyguardLocked: Boolean,
        suppressedInFullLyrics: Boolean,
        lyricLine: String?,
        inApp: Boolean = false,
    ): Boolean = !inApp &&
        enabled &&
        hasPermission &&
        isPlaying &&
        !isKeyguardLocked &&
        !suppressedInFullLyrics &&
        !lyricLine.isNullOrBlank()

    fun hasOverlayPermission(context: Context): Boolean =
        Settings.canDrawOverlays(context.applicationContext)

    fun attach(context: Context) {
        val app = context.applicationContext
        if (appContext != null) return
        appContext = app
        lyricColor = AppPrefs.desktopLyricColor(app)
        ink = resolveInk(color = lyricColor)
        val winCtx = createOverlayWindowContext(app)
        windowContext = winCtx
        windowManager = (winCtx.getSystemService(Context.WINDOW_SERVICE) as? WindowManager)
            ?: (app.getSystemService(Context.WINDOW_SERVICE) as? WindowManager)
        _keyguardLocked.value = queryKeyguardLocked(app)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                val action = intent?.action ?: return
                _keyguardLocked.value = when (action) {
                    Intent.ACTION_SCREEN_OFF -> true
                    Intent.ACTION_USER_PRESENT -> false
                    Intent.ACTION_SCREEN_ON -> queryKeyguardLocked(app)
                    else -> queryKeyguardLocked(app)
                }
                scheduleApply()
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            app.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            app.registerReceiver(receiver, filter)
        }
        screenReceiver = receiver
        scheduleApply()
    }

    fun detach() {
        val app = appContext
        val receiver = screenReceiver
        if (app != null && receiver != null) {
            runCatching { app.unregisterReceiver(receiver) }
        }
        screenReceiver = null
        mainHandler.removeCallbacksAndMessages(null)
        removeViewLocked()
        appContext = null
        windowContext = null
        windowManager = null
        currentLine = null
        isPlaying = false
    }

    fun updateState(enabled: Boolean, isPlaying: Boolean, lyricLine: String?) {
        this.enabled = enabled
        this.isPlaying = isPlaying
        this.currentLine = lyricLine?.trim()?.takeIf { it.isNotEmpty() }
        scheduleApply()
    }

    /** 实时更新桌面歌词颜色，直通窗口立即重绘并刷新 WindowManager 布局（快速连选始终落到最新色）。 */
    fun updateColor(color: DesktopLyricColor) {
        lyricColor = color
        val nextInk = resolveInk(color = color)
        ink = nextInk
        mainHandler.post {
            val tv = overlayView ?: return@post
            tv.applyInk(nextInk)
            val wm = windowManager
            val lp = layoutParams
            if (wm != null && lp != null && tv.isAttachedToWindow) {
                runCatching { wm.updateViewLayout(tv, lp) }
            }
        }
    }

    fun setFullLyricsVisible(visible: Boolean) {
        if (_fullLyricsSuppressed.value != visible) {
            _fullLyricsSuppressed.value = visible
            scheduleApply()
        }
    }

    /** 青律进入前台：立即取消所有挂起展示任务并同步移除悬浮窗，绝不在应用内显示桌面歌词。 */
    fun onActivityStarted() {
        startedActivities = (startedActivities + 1).coerceAtLeast(1)
        mainHandler.removeCallbacksAndMessages(null)
        if (Looper.myLooper() == Looper.getMainLooper()) {
            removeViewLocked()
        } else {
            mainHandler.post { removeViewLocked() }
        }
    }

    /** 青律退至后台：无前台 Activity 后再按播放态恢复桌面歌词。 */
    fun onActivityStopped() {
        startedActivities = (startedActivities - 1).coerceAtLeast(0)
        if (startedActivities == 0) {
            _fullLyricsSuppressed.value = false
            scheduleApply()
        }
    }

    fun onConfigurationChanged() {
        mainHandler.post {
            val ctx = windowContext ?: appContext ?: return@post
            val wm = windowManager ?: return@post
            val tv = overlayView ?: return@post
            val lp = layoutParams ?: return@post
            val spec = measureOverlayLayout(ctx, wm)
            lp.y = spec.anchorY
            lp.width = WindowManager.LayoutParams.WRAP_CONTENT
            tv.maxWidth = spec.widthPx
            tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, spec.textSizeDp)
            if (tv.isAttachedToWindow) {
                runCatching { wm.updateViewLayout(tv, lp) }
            }
        }
    }

    fun refreshPermissionState(context: Context) {
        val app = context.applicationContext
        if (AppPrefs.desktopLyrics(app) && !hasOverlayPermission(app)) {
            AppPrefs.setDesktopLyrics(app, false)
        }
        scheduleApply()
    }

    private fun scheduleApply() {
        mainHandler.post { applyLocked() }
    }

    private fun applyLocked() {
        val app = appContext ?: return
        val winCtx = windowContext ?: app
        val wm = windowManager ?: return
        val hasPerm = hasOverlayPermission(app)
        if (enabled && !hasPerm) {
            AppPrefs.setDesktopLyrics(app, false)
            enabled = false
        }
        val inApp = startedActivities > 0
        if (inApp) {
            removeViewLocked()
            return
        }
        val show = shouldShowDesktopLyrics(
            enabled = enabled,
            hasPermission = hasPerm,
            isPlaying = isPlaying,
            isKeyguardLocked = _keyguardLocked.value,
            suppressedInFullLyrics = _fullLyricsSuppressed.value,
            lyricLine = currentLine,
            inApp = false,
        )
        if (!show) {
            hideViewLocked()
            return
        }
        val line = currentLine ?: return
        val tv = ensureViewLocked(winCtx, wm) ?: return
        _visible.value = true
        val duration = if (animationsDisabled()) 0L else FADE_MS
        if (tv.text?.toString() != line) {
            tv.animate().cancel()
            if (duration == 0L || tv.alpha <= 0.05f) {
                tv.text = line
                tv.isSelected = true
                tv.alpha = 1f
            } else {
                tv.animate()
                    .alpha(0.18f)
                    .setDuration(duration / 2)
                    .withEndAction {
                        tv.text = line
                        tv.isSelected = true
                        tv.animate().alpha(1f).setDuration(duration / 2).start()
                    }
                    .start()
            }
        } else if (tv.alpha < 1f) {
            tv.animate().cancel()
            if (duration == 0L) tv.alpha = 1f
            else tv.animate().alpha(1f).setDuration(duration).start()
        }
    }

    private fun ensureViewLocked(ctx: Context, wm: WindowManager): TextView? {
        overlayView?.let { existing ->
            if (existing.isAttachedToWindow) {
                if (existing.appliedInk != ink) {
                    existing.applyInk(ink)
                    layoutParams?.let { lp -> runCatching { wm.updateViewLayout(existing, lp) } }
                }
                return existing
            }
        }
        val spec = measureOverlayLayout(ctx, wm)
        val tv = LyricText(ctx).apply {
            gravity = Gravity.CENTER
            isSingleLine = true
            maxLines = 1
            maxWidth = spec.widthPx
            ellipsize = TextUtils.TruncateAt.MARQUEE
            marqueeRepeatLimit = -1
            isSelected = true
            includeFontPadding = false
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, spec.textSizeDp)
            applyInk(ink)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            alpha = 0f
        }
        val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = 0
            y = spec.anchorY
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        return try {
            wm.addView(tv, lp)
            overlayView = tv
            layoutParams = lp
            tv
        } catch (e: Exception) {
            Log.w(TAG, "addView overlay failed: ${e.javaClass.simpleName}: ${e.message}")
            _visible.value = false
            null
        }
    }

    private fun createOverlayWindowContext(app: Context): Context {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return app
        return runCatching {
            val dm = app.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
            val display = dm?.getDisplay(Display.DEFAULT_DISPLAY) ?: return app
            val displayCtx = app.createDisplayContext(display)
            displayCtx.createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
        }.getOrDefault(app)
    }

    private fun hideViewLocked() {
        _visible.value = false
        val tv = overlayView ?: return
        tv.animate().cancel()
        val duration = if (animationsDisabled()) 0L else FADE_MS
        if (duration == 0L || !tv.isAttachedToWindow) {
            removeViewLocked()
        } else {
            tv.animate()
                .alpha(0f)
                .setDuration(duration)
                .withEndAction {
                    if (!_visible.value) removeViewLocked()
                }
                .start()
        }
    }

    private fun removeViewLocked() {
        val tv = overlayView
        val wm = windowManager
        overlayView = null
        layoutParams = null
        _visible.value = false
        if (tv != null && wm != null && tv.isAttachedToWindow) {
            tv.animate().cancel()
            runCatching { wm.removeViewImmediate(tv) }
        }
    }

    private fun measureOverlayLayout(ctx: Context, wm: WindowManager): OverlayLayoutSpec {
        val resources = ctx.resources
        val density = resources.displayMetrics.density
        val fontScale = resources.configuration.fontScale
        var screenWidthPx = resources.displayMetrics.widthPixels
        var cutoutBottomPx = 0
        var statusBarTopPx = fallbackStatusBarHeight(ctx)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                val metrics = wm.currentWindowMetrics
                val bounds = metrics.bounds
                if (bounds.width() > 0) screenWidthPx = bounds.width()
                val insets = metrics.windowInsets
                statusBarTopPx = insets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top
                val cutout = insets.displayCutout
                if (cutout != null) {
                    val topRectBottom = cutout.boundingRectTop.bottom
                    val topHalfBottom = cutout.boundingRects
                        .filter { it.top < bounds.height() / 4 }
                        .maxOfOrNull { it.bottom } ?: 0
                    cutoutBottomPx = maxOf(topRectBottom, topHalfBottom, cutout.safeInsetTop)
                }
            }.onFailure { e ->
                Log.w(TAG, "currentWindowMetrics fallback: ${e.message}")
            }
        } else {
            @Suppress("DEPRECATION")
            val dm = DisplayMetrics().also { wm.defaultDisplay?.getRealMetrics(it) }
            if (dm.widthPixels > 0) screenWidthPx = dm.widthPixels
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                @Suppress("DEPRECATION")
                val cutout = wm.defaultDisplay?.cutout
                if (cutout != null) {
                    cutoutBottomPx = maxOf(cutout.safeInsetTop, cutout.boundingRectTop.bottom)
                }
            }
        }
        return computeOverlayLayout(
            screenWidthPx = screenWidthPx,
            cutoutBottomPx = cutoutBottomPx,
            statusBarTopPx = statusBarTopPx,
            density = density,
            fontScale = fontScale,
        )
    }

    private fun fallbackStatusBarHeight(app: Context): Int {
        val id = app.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) app.resources.getDimensionPixelSize(id) else (28f * app.resources.displayMetrics.density).roundToInt()
    }

    private fun queryKeyguardLocked(app: Context): Boolean {
        val km = app.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager ?: return false
        return km.isKeyguardLocked
    }

    private fun animationsDisabled(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !ValueAnimator.areAnimatorsEnabled()
}
