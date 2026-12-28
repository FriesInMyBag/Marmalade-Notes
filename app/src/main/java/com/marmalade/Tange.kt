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
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast

// O = orange, K = black eye, . = empty
private val SPRITE = listOf(
    ".O.........O.",
    "..OO.....OO..",
    "...OO...OO...",
    "....OOOOO....",
    "....OKOKO....",
    "OOOOOKOKOOOOO",
    "....OOOOO....",
    "...OO...OO...",
    "..OO.....OO..",
    ".O.........O."
)

private class TangeView(context: Context, val cell: Int) : View(context) {
    private val brush = Paint()

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(SPRITE[0].length * cell, SPRITE.size * cell)

    override fun onDraw(canvas: Canvas) {
        SPRITE.forEachIndexed { y, row ->
            row.forEachIndexed { x, c ->
                if (c != '.') {
                    brush.color = if (c == 'K') 0xFF000000.toInt() else 0xFFF26B1D.toInt()
                    canvas.drawRect(
                        (x * cell).toFloat(), (y * cell).toFloat(),
                        ((x + 1) * cell).toFloat(), ((y + 1) * cell).toFloat(), brush
                    )
                }
            }
        }
    }
}

// Brings Tange out, or sends him home if he's already out
fun toggleTange(context: Context) {
    if (!android.provider.Settings.canDrawOverlays(context)) {
        Toast.makeText(context, "Allow Marmalade to display over other apps, then tap Tange again", Toast.LENGTH_LONG).show()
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

    private var tange: View? = null
    private var house: View? = null
    private val windows by lazy { getSystemService(WindowManager::class.java) }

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

    @SuppressLint("ClickableViewAccessibility")
    private fun appear() {
        val d = resources.displayMetrics.density
        val view = TangeView(this, (5 * d).toInt())
        val spot = layout().apply {
            gravity = Gravity.TOP or Gravity.START
            x = (40 * d).toInt()
            y = (200 * d).toInt()
        }
        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        view.setOnTouchListener { _, e ->
            val screen = resources.displayMetrics
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = spot.x
                    startY = spot.y
                    touchX = e.rawX
                    touchY = e.rawY
                    showHouse()
                }
                MotionEvent.ACTION_MOVE -> {
                    spot.x = startX + (e.rawX - touchX).toInt()
                    spot.y = startY + (e.rawY - touchY).toInt()
                    windows.updateViewLayout(view, spot)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    hideHouse()
                    val atHouse = e.rawY > screen.heightPixels - 170 * d &&
                        kotlin.math.abs(e.rawX - screen.widthPixels / 2f) < 80 * d
                    if (e.actionMasked == MotionEvent.ACTION_UP && atHouse) stopSelf()
                }
            }
            true
        }
        windows.addView(view, spot)
        tange = view
        out = true
    }

    private fun showHouse() {
        if (house != null) return
        val view = TextView(this).apply { text = "🏠"; textSize = 48f }
        val spot = layout().apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = (48 * resources.displayMetrics.density).toInt()
        }
        windows.addView(view, spot)
        house = view
    }

    private fun hideHouse() {
        house?.let { windows.removeView(it) }
        house = null
    }

    override fun onDestroy() {
        hideHouse()
        tange?.let { windows.removeView(it) }
        tange = null
        out = false
        super.onDestroy()
    }
}
