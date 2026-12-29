package com.marmalade

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

private val SKIN = 0xFFD77757.toInt()

// O = body, K = black eye, . = empty
private val FREE_ART = listOf(
    ".OO.....OO.",
    "..OO...OO..",
    "...OO.OO...",
    "....OOO....",
    "OOOOKOKOOOO",
    "OOOOOOOOOOO",
    "....OOO....",
    "...OO.OO...",
    "..OO...OO..",
    ".OO.....OO."
)
private val BOTTOM_ART = listOf(
    "...OKOKO...",
    "OOOOOOOOOOO"
)
private val TOP_ART = BOTTOM_ART.reversed()
private val LEFT_ART = BOTTOM_ART[0].map { "O$it" }
private val RIGHT_ART = BOTTOM_ART[0].map { "${it}O" }

enum class TangeSide { FREE, BOTTOM, TOP, LEFT, RIGHT }

// pad = invisible extra space so flat Tange is easy to grab
class TangeView(context: Context, val cell: Int, val pad: Int) : View(context) {
    var side = TangeSide.FREE
        set(value) {
            field = value
            requestLayout()
            invalidate()
        }
    var squash = 1f
        set(value) {
            field = value
            invalidate()
        }
    private val brush = Paint()
    private var shut = false
    private var happy = false
    private var lookX = 0
    private var lookY = 0

    private val blink: Runnable = object : Runnable {
        override fun run() {
            shut = !shut
            invalidate()
            postDelayed(this, if (shut) 140L else (2500L..5500L).random())
        }
    }
    private val calm = Runnable {
        happy = false
        invalidate()
    }

    fun pet() {
        happy = true
        invalidate()
        removeCallbacks(calm)
        postDelayed(calm, 1200)
    }

    fun look(x: Int, y: Int) {
        if (x == lookX && y == lookY) return
        lookX = x
        lookY = y
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        removeCallbacks(blink)
        postDelayed(blink, 2000)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(blink)
        removeCallbacks(calm)
        shut = false
        happy = false
        super.onDetachedFromWindow()
    }

    fun widthFor(s: TangeSide) = when (s) {
        TangeSide.LEFT, TangeSide.RIGHT -> 2 * cell + pad
        else -> 11 * cell
    }

    fun heightFor(s: TangeSide) = when (s) {
        TangeSide.FREE -> 10 * cell
        TangeSide.TOP, TangeSide.BOTTOM -> 2 * cell + pad
        else -> 11 * cell
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(widthFor(side), heightFor(side))

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        // Stops the "back" swipe from stealing him off the side walls
        if (Build.VERSION.SDK_INT >= 29) systemGestureExclusionRects = listOf(Rect(0, 0, width, height))
    }

    private fun square(canvas: Canvas, x: Float, y: Float, w: Float, h: Float) =
        canvas.drawRect(x, y, x + w, y + h, brush)

    private val onWall get() = side == TangeSide.LEFT || side == TangeSide.RIGHT

    // Happy eyes, turned to match the border he's on
    private fun happyEye(canvas: Canvas, cx: Float, cy: Float, u: Float) {
        val left = cx - u * (if (onWall) 3 else 5) / 2
        val top = cy - u * (if (onWall) 5 else 3) / 2
        listOf(0 to 2, 1 to 1, 2 to 0, 3 to 1, 4 to 2).forEach { (a, b) ->
            val (x, y) = when (side) {
                TangeSide.LEFT -> (2 - b) to a
                TangeSide.RIGHT -> b to a
                TangeSide.TOP -> a to (2 - b)
                else -> a to b
            }
            square(canvas, left + x * u, top + y * u, u, u)
        }
    }

    private fun drawEye(canvas: Canvas, x: Float, y: Float) {
        val u = cell / 4f
        val full = cell.toFloat()
        brush.color = 0xFF000000.toInt()
        when {
            happy -> happyEye(canvas, x + cell / 2f, y + cell / 2f, u)
            // Closed eyes turn with him too
            shut && onWall -> square(canvas, x + u * 1.5f, y, u, full)
            shut -> square(canvas, x, y + u * 1.5f, full, u)
            else -> square(canvas, x + lookX * u, y + lookY * u, full, full)
        }
    }

    override fun onDraw(canvas: Canvas) {
        val art = when (side) {
            TangeSide.FREE -> FREE_ART
            TangeSide.BOTTOM -> BOTTOM_ART
            TangeSide.TOP -> TOP_ART
            TangeSide.LEFT -> LEFT_ART
            TangeSide.RIGHT -> RIGHT_ART
        }
        val dx = if (side == TangeSide.RIGHT) pad else 0
        val dy = if (side == TangeSide.BOTTOM) pad else 0
        canvas.save()
        if (side == TangeSide.FREE) canvas.scale(1f, squash, width / 2f, height.toFloat())
        // Body first, then the eyes on top
        brush.color = SKIN
        art.forEachIndexed { y, row ->
            row.forEachIndexed { x, c ->
                if (c != '.') square(
                    canvas, (dx + x * cell).toFloat(), (dy + y * cell).toFloat(), cell.toFloat(), cell.toFloat()
                )
            }
        }
        art.forEachIndexed { y, row ->
            row.forEachIndexed { x, c ->
                if (c == 'K') drawEye(canvas, (dx + x * cell).toFloat(), (dy + y * cell).toFloat())
            }
        }
        canvas.restore()
    }
}

// Brings Tange out, or sends him home if he's already out
fun toggleTange(context: Context) {
    if (!android.provider.Settings.canDrawOverlays(context)) {
        Toast.makeText(context, "Allow Marmalade to display over other apps, then try again", Toast.LENGTH_LONG).show()
        context.startActivity(
            Intent(
                android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}")
            )
        )
        return
    }
    val service = Intent(context, TangeService::class.java)
    if (TangeService.out) context.stopService(service) else context.startForegroundService(service)
}

class TangeService : Service() {
    companion object {
        var out = false
    }

    private var tange: TangeView? = null
    private var house: View? = null
    private var probe: View? = null
    private lateinit var spot: WindowManager.LayoutParams
    private val windows by lazy { getSystemService(WindowManager::class.java) }
    private val handler = Handler(Looper.getMainLooper())

    private var px = 0f
    private var py = 0f
    private var vx = 0f
    private var vy = 0f
    private var lastTime = 0L

    private val d get() = resources.displayMetrics.density
    private val areaW get() = probe?.width?.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
    private val areaH get() = probe?.height?.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "home") {
            stopSelf()
            return START_NOT_STICKY
        }
        notifyOut()
        if (!android.provider.Settings.canDrawOverlays(this)) stopSelf()
        else if (tange == null) appear()
        return START_NOT_STICKY
    }

    private fun notifyOut() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("tange", "Tange", NotificationManager.IMPORTANCE_LOW)
        )
        val home = PendingIntent.getService(
            this, 0, Intent(this, TangeService::class.java).setAction("home"), PendingIntent.FLAG_IMMUTABLE
        )
        val note = Notification.Builder(this, "tange")
            .setSmallIcon(android.R.drawable.star_on)
            .setContentTitle("Tange is out")
            .addAction(Notification.Action.Builder(null, "Send home", home).build())
            .build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, note)
    }

    private fun layout() = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
    )

    // An invisible, untouchable window that measures where the borders are
    private fun addProbe() {
        val view = View(this)
        val full = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply { alpha = 0f }
        view.addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
            val resized = r - l != oldR - oldL || b - t != oldB - oldT
            // Screen rotated or bars changed: stick to the new border
            if (resized && oldR > oldL) handler.post {
                tange?.let { if (it.side != TangeSide.FREE) stick(it.side) }
            }
        }
        windows.addView(view, full)
        probe = view
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun appear() {
        addProbe()
        val view = TangeView(this, (10 * d).toInt(), (14 * d).toInt())
        px = 40 * d
        py = 200 * d
        spot = layout().apply {
            gravity = Gravity.TOP or Gravity.START
            x = px.toInt()
            y = py.toInt()
        }
        var startX = 0f
        var startY = 0f
        var touchX = 0f
        var touchY = 0f
        var lastX = 0f
        var lastY = 0f
        var moved = false
        var from = TangeSide.FREE
        val trail = ArrayDeque<Triple<Long, Float, Float>>()
        val slop = ViewConfiguration.get(this).scaledTouchSlop

        fun direction(amount: Float) = if (amount > 2 * d) 1 else if (amount < -2 * d) -1 else 0

        view.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    halt()
                    from = view.side
                    view.squash = 1f
                    touchX = e.rawX
                    touchY = e.rawY
                    lastX = e.rawX
                    lastY = e.rawY
                    moved = false
                    trail.clear()
                    trail.add(Triple(e.eventTime, e.rawX, e.rawY))
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!moved && hypot(e.rawX - touchX, e.rawY - touchY) > slop) {
                        moved = true
                        pop()
                        startX = px
                        startY = py
                        touchX = e.rawX
                        touchY = e.rawY
                        showHouse()
                    }
                    if (moved) {
                        px = (startX + e.rawX - touchX).coerceIn(0f, maxX())
                        py = (startY + e.rawY - touchY).coerceIn(0f, maxY())
                        move()
                        val lookX = direction(e.rawX - lastX)
                        val lookY = direction(e.rawY - lastY)
                        if (lookX != 0 || lookY != 0) view.look(lookX, lookY)
                    }
                    lastX = e.rawX
                    lastY = e.rawY
                    trail.add(Triple(e.eventTime, e.rawX, e.rawY))
                    while (trail.size > 1 && e.eventTime - trail.first().first > 100) trail.removeFirst()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    hideHouse()
                    view.look(0, 0)
                    trail.add(Triple(e.eventTime, e.rawX, e.rawY))
                    while (trail.size > 1 && e.eventTime - trail.first().first > 100) trail.removeFirst()
                    val first = trail.first()
                    val seconds = (e.eventTime - first.first) / 1000f
                    val speedX = if (seconds > 0) (e.rawX - first.second) / seconds else 0f
                    val speedY = if (seconds > 0) (e.rawY - first.third) / seconds else 0f
                    val atHouse = moved &&
                        py + view.heightFor(TangeSide.FREE) / 2f > areaH - 170 * d &&
                        abs(px + view.widthFor(TangeSide.FREE) / 2f - areaW / 2f) < 80 * d
                    when {
                        !moved -> {
                            // A tap pets him
                            if (e.actionMasked == MotionEvent.ACTION_UP) view.pet()
                            if (from == TangeSide.FREE) fall() else stick(from)
                        }
                        e.actionMasked == MotionEvent.ACTION_UP && atHouse -> stopSelf()
                        else -> release(speedX, speedY)
                    }
                }
            }
            true
        }
        windows.addView(view, spot)
        tange = view
        out = true
        fall()
    }

    private fun maxX(): Float {
        val view = tange ?: return 0f
        return (areaW - view.widthFor(view.side)).coerceAtLeast(0).toFloat()
    }

    private fun maxY(): Float {
        val view = tange ?: return 0f
        return (areaH - view.heightFor(view.side)).coerceAtLeast(0).toFloat()
    }

    private fun move() {
        val view = tange ?: return
        spot.x = px.roundToInt()
        spot.y = py.roundToInt()
        windows.updateViewLayout(view, spot)
    }

    private fun halt() {
        handler.removeCallbacksAndMessages(null)
    }

    // Changes shape while keeping him centered on the same place
    private fun reshape(side: TangeSide) {
        val view = tange ?: return
        val cx = px + view.widthFor(view.side) / 2f
        val cy = py + view.heightFor(view.side) / 2f
        view.side = side
        px = (cx - view.widthFor(side) / 2f).coerceIn(0f, maxX())
        py = (cy - view.heightFor(side) / 2f).coerceIn(0f, maxY())
    }

    private fun pop() {
        if (tange?.side == TangeSide.FREE) return
        reshape(TangeSide.FREE)
        move()
    }

    private fun stick(side: TangeSide) {
        val view = tange ?: return
        halt()
        view.squash = 1f
        reshape(side)
        when (side) {
            TangeSide.LEFT -> px = 0f
            TangeSide.RIGHT -> px = maxX()
            TangeSide.TOP -> py = 0f
            TangeSide.BOTTOM -> py = maxY()
            TangeSide.FREE -> {}
        }
        move()
    }

    private fun release(speedX: Float, speedY: Float) {
        val flick = 700 * d
        // Touching a wall: he holds on unless flicked away from it
        val touching = 8 * d
        when {
            px <= touching && speedX < flick -> return stick(TangeSide.LEFT)
            maxX() - px <= touching && speedX > -flick -> return stick(TangeSide.RIGHT)
            py <= touching && speedY < flick -> return stick(TangeSide.TOP)
        }
        // A flick sends him flying
        if (hypot(speedX, speedY) > flick) {
            vx = speedX.coerceIn(-2500 * d, 2500 * d)
            vy = speedY.coerceIn(-2500 * d, 2500 * d)
            startFlying()
            return
        }
        // A gentle drop near a border grabs it, otherwise he falls
        val nearest = listOf(
            TangeSide.LEFT to px,
            TangeSide.RIGHT to maxX() - px,
            TangeSide.TOP to py,
            TangeSide.BOTTOM to maxY() - py
        ).minByOrNull { it.second }
        if (nearest != null && nearest.second < 40 * d) stick(nearest.first) else fall()
    }

    private fun fall() {
        vx = 0f
        vy = 0f
        startFlying()
    }

    private fun startFlying() {
        halt()
        lastTime = SystemClock.uptimeMillis()
        handler.post(fly)
    }

    private val fly: Runnable = object : Runnable {
        override fun run() {
            val view = tange ?: return
            val now = SystemClock.uptimeMillis()
            val dt = ((now - lastTime) / 1000f).coerceAtMost(0.032f)
            lastTime = now
            vy += 2200 * d * dt
            px += vx * dt
            py += vy * dt
            view.squash = (view.squash + dt * 3).coerceAtMost(1f)
            when {
                px <= 0f && vx < 0 -> {
                    px = 0f
                    stick(TangeSide.LEFT)
                    return
                }
                px >= maxX() && vx > 0 -> {
                    px = maxX()
                    stick(TangeSide.RIGHT)
                    return
                }
                py <= 0f && vy < 0 -> {
                    py = 0f
                    stick(TangeSide.TOP)
                    return
                }
                py >= maxY() && vy > 0 -> {
                    py = maxY()
                    px = px.coerceIn(0f, maxX())
                    if (vy > 500 * d) {
                        // Bounce
                        vy = -vy * 0.35f
                        vx *= 0.6f
                        view.squash = 0.6f
                    } else {
                        // Land: squish, then go flat
                        view.squash = 0.55f
                        move()
                        handler.postDelayed({ stick(TangeSide.BOTTOM) }, 180)
                        return
                    }
                }
            }
            px = px.coerceIn(0f, maxX())
            move()
            handler.postDelayed(this, 16)
        }
    }

    private fun showHouse() {
        if (house != null) return
        val view = TextView(this).apply { text = "🏠"; textSize = 48f }
        val place = layout().apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = (48 * d).toInt()
        }
        windows.addView(view, place)
        house = view
    }

    private fun hideHouse() {
        house?.let { windows.removeView(it) }
        house = null
    }

    override fun onDestroy() {
        halt()
        hideHouse()
        tange?.let { windows.removeView(it) }
        tange = null
        probe?.let { windows.removeView(it) }
        probe = null
        out = false
        super.onDestroy()
    }
}
