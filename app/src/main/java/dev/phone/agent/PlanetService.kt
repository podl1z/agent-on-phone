package dev.phone.agent

import android.animation.ValueAnimator
import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import android.view.*
import android.widget.ImageView
import android.widget.Toast
import androidx.core.content.ContextCompat
import kotlin.math.roundToInt

data class PlanetAnchor(val right: Boolean = true, val fraction: Float = .55f)

data class PlanetPosition(val x: Int, val y: Int)

// Store an edge and relative height. Recompute the position on rotation or density changes.
class PlanetBounds(width: Int, height: Int, size: Int, gap: Int, top: Int, bottom: Int) {
    private val maxX = (width - size).coerceAtLeast(0)
    private val maxY = (height - size).coerceAtLeast(0)
    private val left = gap.coerceIn(0, maxX / 2)
    private val right = maxX - left
    private val minY = (top + gap).coerceIn(0, maxY)
    private val endY = (maxY - bottom - gap).coerceIn(minY, maxY)

    fun clamp(x: Int, y: Int) = PlanetPosition(x.coerceIn(left, right), y.coerceIn(minY, endY))

    fun at(anchor: PlanetAnchor) =
        PlanetPosition(
            if (anchor.right) right else left,
            minY + ((endY - minY) * anchor.fraction.coerceIn(0f, 1f)).roundToInt(),
        )

    fun snap(x: Int, y: Int) =
        PlanetAnchor(
            x >= maxX / 2,
            (y.coerceIn(minY, endY) - minY).toFloat() / (endY - minY).coerceAtLeast(1),
        )
}

class PlanetService : Service() {
    private val access
        get() = (application as AgentApp).quick

    private val windows by lazy { getSystemService(WindowManager::class.java) }
    private val appOps by lazy { getSystemService(AppOpsManager::class.java) }
    private var bubble: ImageView? = null
    private var moving: ValueAnimator? = null
    private var observing = false
    private var stopped = false

    private val screen =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_SCREEN_OFF) remove() else refresh()
            }
        }
    private val permission = AppOpsManager.OnOpChangedListener { _, pkg ->
        if (pkg == packageName) mainHandler.post { refresh() }
    }
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            val notice = access.notification(true)
            if (Build.VERSION.SDK_INT >= 34)
                startForeground(
                    QuickAccess.NOTIFICATION,
                    notice,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
                )
            else startForeground(QuickAccess.NOTIFICATION, notice)
            if (!access.planet) {
                stopSelf()
                return START_NOT_STICKY
            }
            if (!observing) {
                ContextCompat.registerReceiver(
                    this,
                    screen,
                    IntentFilter().apply {
                        addAction(Intent.ACTION_SCREEN_OFF)
                        addAction(Intent.ACTION_SCREEN_ON)
                        addAction(Intent.ACTION_USER_PRESENT)
                    },
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                )
                observing = true
                runCatching {
                    appOps.startWatchingMode(
                        AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW,
                        packageName,
                        permission,
                    )
                }
                access.serviceChanged(::refresh)
            }
            refresh()
        } catch (_: RuntimeException) {
            fail(
                "Не удалось запустить планету. Проверь разрешения на уведомления и всплывающие окна."
            )
        }
        return if (stopped) START_NOT_STICKY else START_STICKY
    }

    private fun fail(reason: String) {
        if (stopped) return
        stopped = true
        remove()
        access.unavailable(reason)
        stopSelf()
    }

    private fun refresh() {
        if (stopped) return
        if (!Settings.canDrawOverlays(this)) {
            fail("Android отключил показ поверх других приложений. Разреши его снова.")
            return
        }
        val hide =
            !access.planet ||
                access.inAgent ||
                getSystemService(KeyguardManager::class.java).isKeyguardLocked ||
                !getSystemService(PowerManager::class.java).isInteractive
        if (hide) remove()
        else if (bubble == null)
            try {
                show()
            } catch (_: RuntimeException) {
                fail(
                    "Не удалось показать планету. Проверь разрешения OriginOS на всплывающие окна."
                )
            }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    private fun bounds(size: Int): PlanetBounds {
        if (Build.VERSION.SDK_INT >= 30) {
            val display = windows.currentWindowMetrics
            val bars =
                display.windowInsets.getInsetsIgnoringVisibility(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                )
            return PlanetBounds(
                display.bounds.width(),
                display.bounds.height(),
                size,
                maxOf(dp(5), bars.left, bars.right),
                bars.top,
                bars.bottom,
            )
        }
        val display = resources.displayMetrics
        return PlanetBounds(display.widthPixels, display.heightPixels, size, dp(5), dp(28), dp(18))
    }

    // GestureDetector routes taps and holds through performClick and performLongClick.
    @android.annotation.SuppressLint("ClickableViewAccessibility", "RtlHardcoded")
    private fun show() {
        val size = dp(58)
        val limits = bounds(size)
        val initial = limits.at(access.anchor)
        val params =
            WindowManager.LayoutParams(
                    size,
                    size,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT,
                )
                .apply {
                    gravity = Gravity.TOP or Gravity.LEFT
                    x = initial.x
                    y = initial.y
                    title = "Планета агента"
                    if (Build.VERSION.SDK_INT >= 30) setFitInsetsTypes(0)
                }

        val view =
            ImageView(this).apply {
                setImageResource(R.drawable.ic_planet)
                contentDescription = "Открыть окно агента"
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                setOnClickListener {
                    if (getSystemService(KeyguardManager::class.java).isKeyguardLocked)
                        return@setOnClickListener
                    access.recordRequest(EntryPoint.PLANET)
                    try {
                        startActivity(access.intent(EntryPoint.PLANET))
                    } catch (_: RuntimeException) {
                        access.report(
                            "Android заблокировал вызов с планеты. Проверь запуск окон из фона."
                        )
                        Toast.makeText(
                                this@PlanetService,
                                "Не удалось открыть окно. Попробуй плитку.",
                                Toast.LENGTH_SHORT,
                            )
                            .show()
                    }
                }
                setOnLongClickListener {
                    access.setPlanetEnabled(false)
                    Toast.makeText(
                            this@PlanetService,
                            "Планета отключена. Вернуть её можно в «Быстром вызове».",
                            Toast.LENGTH_SHORT,
                        )
                        .show()
                    true
                }
            }
        fun place(point: PlanetPosition) {
            if (view !== bubble) return
            params.x = point.x
            params.y = point.y
            try {
                windows.updateViewLayout(view, params)
            } catch (_: RuntimeException) {
                fail("Окно планеты недоступно. Включи её заново.")
            }
        }
        var dragged = false
        var startX = 0f
        var startY = 0f
        val gesture =
            GestureDetector(
                this,
                object : GestureDetector.SimpleOnGestureListener() {
                    override fun onDown(e: MotionEvent): Boolean {
                        moving?.cancel()
                        dragged = false
                        startX = e.rawX - params.x
                        startY = e.rawY - params.y
                        view.animate().scaleX(.92f).scaleY(.92f).setDuration(100).start()
                        return true
                    }

                    override fun onScroll(
                        e1: MotionEvent?,
                        e2: MotionEvent,
                        dx: Float,
                        dy: Float,
                    ): Boolean {
                        dragged = true
                        place(
                            limits.clamp(
                                (e2.rawX - startX).roundToInt(),
                                (e2.rawY - startY).roundToInt(),
                            )
                        )
                        return true
                    }

                    override fun onSingleTapUp(e: MotionEvent) = view.performClick()

                    override fun onLongPress(e: MotionEvent) {
                        if (!dragged) view.performLongClick()
                    }
                },
            )
        view.setOnTouchListener { _, event ->
            gesture.onTouchEvent(event)
            if (
                event.actionMasked == MotionEvent.ACTION_UP ||
                    event.actionMasked == MotionEvent.ACTION_CANCEL
            ) {
                view.animate().scaleX(1f).scaleY(1f).setDuration(130).start()
                if (dragged) {
                    val anchor = limits.snap(params.x, params.y)
                    access.anchor = anchor
                    val target = limits.at(anchor)
                    moving =
                        ValueAnimator.ofInt(params.x, target.x).apply {
                            duration = 190
                            addUpdateListener {
                                place(PlanetPosition(it.animatedValue as Int, target.y))
                            }
                            start()
                        }
                }
            }
            true
        }
        windows.addView(view, params)
        bubble = view
    }

    private fun remove() {
        moving?.cancel()
        moving = null
        val view = bubble ?: return
        bubble = null
        view.animate().cancel()
        runCatching { windows.removeViewImmediate(view) }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        remove()
        refresh()
    }

    override fun onDestroy() {
        stopped = true
        mainHandler.removeCallbacksAndMessages(null)
        if (observing) {
            unregisterReceiver(screen)
            runCatching { appOps.stopWatchingMode(permission) }
        }
        remove()
        stopForeground(STOP_FOREGROUND_REMOVE)
        access.serviceChanged(null)
        access.refreshNotice()
        super.onDestroy()
    }
}
