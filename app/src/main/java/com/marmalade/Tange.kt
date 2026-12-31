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
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.text.DateFormat
import java.util.Date
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

private val SKIN = 0xFFD77757.toInt()
private val ORANGE = 0xFFFF8A3D.toInt()
private val GREY = 0xFFF0F0F0.toInt()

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

// Keeps the note in the app and the paper from overwriting each other
object TangeLink {
    var saveApp: (() -> Unit)? = null
    var loadApp: (() -> Unit)? = null
    var loadPaper: (() -> Unit)? = null
}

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

// Tange holding his white paper
@SuppressLint("ClickableViewAccessibility")
private class TangePaper(
    base: Context,
    private val id: Long,
    private val areaW: Int,
    private val areaH: Int,
    private val onFold: () -> Unit,
    private val onFull: (Long, Int) -> Unit
) {
    private val context = ContextThemeWrapper(base, android.R.style.Theme_Material_Light_NoActionBar)
    private val windows = base.getSystemService(WindowManager::class.java)
    private val keyboard = base.getSystemService(InputMethodManager::class.java)
    private val store = NoteStore(base.applicationContext)
    private val d = base.resources.displayMetrics.density

    private val cell = (10 * d).toInt()
    private val width = minOf((areaW * 0.78f).toInt(), (380 * d).toInt())
    private val sheetH = maxOf((areaH * 0.3f).toInt(), (170 * d).toInt())
    private val rowH = (36 * d).toInt()
    private var paperH = sheetH
    private val height get() = 7 * cell + paperH

    private var x = (areaW - width) / 2
    private var restY = ((areaH - height) / 2).coerceAtLeast(0)
    private var focused = false
    private var dirty = false
    private var toolsOpen = false
    private var num = 1
    private var uid = 0L

    private val edit = RichEditText(context)
    private val layer = TangeBoxLayer(context, store, id, edit)
    private val holder = TangeView(context, cell, 0)
    private val title = TextView(context)
    private val pages = TextView(context)
    private val sheet = LinearLayout(context)
    private val tools = LinearLayout(context)
    private val slider = SeekBar(context)
    private val sizeLabel = TextView(context)
    private val refreshers = mutableListOf<() -> Unit>()
    private val lookAway = Runnable { holder.look(0, 0) }
    private val saver = Runnable { save() }

    private val root: FrameLayout = object : FrameLayout(context) {
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            // A touch somewhere else gives the keyboard back to that app
            if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                layer.deselect()
                rest()
                return true
            }
            return super.dispatchTouchEvent(event)
        }

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                if (event.action == KeyEvent.ACTION_UP) rest()
                return true
            }
            return super.dispatchKeyEvent(event)
        }
    }

    private val baseFlags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
        WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH

    private val spot = WindowManager.LayoutParams(
        width, height,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        baseFlags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
    }

    private fun dp(v: Int) = (v * d).toInt()

    private fun button(label: String, action: () -> Unit) = TextView(context).apply {
        text = label
        textSize = 20f
        setTextColor(0xFF000000.toInt())
        gravity = Gravity.CENTER
        setOnClickListener { action() }
    }

    // A rounded tool button. "ring" marks it with an outline so its own color stays visible.
    private fun chip(
        label: String, fill: Int = GREY, ring: Boolean = false,
        on: () -> Boolean = { false }, action: () -> Unit
    ): TextView {
        val view = TextView(context)
        view.text = label
        view.textSize = 13f
        view.setTextColor(0xFF000000.toInt())
        view.gravity = Gravity.CENTER
        view.minWidth = dp(34)
        view.setPadding(dp(10), 0, dp(10), 0)
        view.setOnClickListener {
            action()
            refresh()
        }
        refreshers.add {
            val active = on()
            view.background = GradientDrawable().apply {
                cornerRadius = 15 * d
                setColor(if (active && !ring) ORANGE else fill)
                if (active && ring) setStroke(dp(2), 0xFF000000.toInt())
            }
        }
        return view
    }

    private fun refresh() = refreshers.forEach { it() }

    private fun spaced() = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30))
        .apply { marginEnd = dp(6) }

    // A row of tools that scrolls sideways
    private fun row(views: List<View>): View {
        val line = LinearLayout(context)
        line.gravity = Gravity.CENTER_VERTICAL
        line.setPadding(dp(8), 0, dp(8), 0)
        views.forEach { line.addView(it, spaced()) }
        val scroll = HorizontalScrollView(context)
        scroll.isHorizontalScrollBarEnabled = false
        scroll.addView(line, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, rowH))
        return scroll
    }

    private fun setSize(value: Int) {
        val size = value.coerceIn(10, 48)
        edit.resize(size)
        showSize(size)
        refresh()
    }

    private fun showSize(size: Int) {
        slider.progress = size - 10
        sizeLabel.text = "$size"
    }

    private fun selectWord() {
        val at = edit.selectionStart.coerceAtLeast(0)
        val hit = words(edit.text.toString()).lastOrNull { it.range.first <= at } ?: return
        edit.setSelection(hit.range.first, hit.range.last + 1)
    }

    private fun addPage() {
        save()
        store.addPage(id)
        load(store.pageCount(id))
        TangeLink.loadApp?.invoke()
    }

    // Steps aside while you choose a link or picture. "old" is the box being changed.
    private fun pick(wantsImage: Boolean, old: LinkBox? = null) {
        save()
        rest()
        TangePick.onLink = { note, page, word, index ->
            if (old == null) layer.add(note, page, word, index)
            else layer.replace(old, note, page, word, index)
            TangeLink.loadApp?.invoke()
        }
        TangePick.onImage = { picked ->
            if (old == null) layer.add(0L, 0L, "", picked)
            else layer.replace(old, 0L, 0L, "", picked)
            TangeLink.loadApp?.invoke()
        }
        TangePick.onDone = { root.visibility = View.VISIBLE }
        root.visibility = View.GONE
        context.startActivity(
            Intent(context, TangePickActivity::class.java)
                .putExtra("note", id)
                .putExtra("image", wantsImage)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    private fun buildTools() {
        tools.orientation = LinearLayout.VERTICAL
        tools.visibility = View.GONE

        val fonts = SLOT_NAMES.mapIndexed { i, name ->
            chip(name, on = { edit.current and FONT_MASK == i }) { edit.style(FONT_MASK, i) }
        }
        val styles = listOf("B" to BOLD, "I" to ITALIC, "U" to UNDER, "S" to STRIKE).map { (name, bit) ->
            chip(name, on = { edit.current and bit != 0 }) { edit.toggle(bit) }
        }
        val normal = chip("D", on = { edit.current >= 0 }) {
            edit.resize(0)
            showSize(NORMAL_SIZE)
        }
        tools.addView(row(fonts + styles + normal), LinearLayout.LayoutParams(-1, rowH))

        val sizes = LinearLayout(context)
        sizes.gravity = Gravity.CENTER_VERTICAL
        sizes.setPadding(dp(8), 0, dp(8), 0)
        slider.max = 38
        slider.progressTintList = ColorStateList.valueOf(ORANGE)
        slider.thumbTintList = ColorStateList.valueOf(ORANGE)
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) setSize(progress + 10)
            }
            override fun onStartTrackingTouch(bar: SeekBar?) {}
            override fun onStopTrackingTouch(bar: SeekBar?) {}
        })
        sizeLabel.setTextColor(0xFF000000.toInt())
        sizeLabel.gravity = Gravity.CENTER
        sizes.addView(chip("−") { setSize(slider.progress + 9) }, spaced())
        sizes.addView(slider, LinearLayout.LayoutParams(0, rowH, 1f))
        sizes.addView(chip("+") { setSize(slider.progress + 11) }, spaced())
        sizes.addView(sizeLabel, LinearLayout.LayoutParams(dp(26), rowH))
        tools.addView(sizes, LinearLayout.LayoutParams(-1, rowH))

        val adds = listOf(
            chip("+ Link") { pick(false) },
            chip("+ Image") { pick(true) }
        )
        val marks = listOf("No mark", "Yellow", "Orange", "Green", "Pink").mapIndexed { i, name ->
            chip(
                name, fill = if (i == 0) GREY else MARKS[i], ring = true,
                on = { (edit.current and MARK_MASK) shr 6 == i }
            ) { edit.style(MARK_MASK, i shl 6) }
        }
        val extras = listOf(
            chip("Word") {
                if (!focused) wake()
                selectWord()
            },
            chip("All") {
                if (!focused) wake()
                edit.selectAll()
            },
            chip("Undo") { edit.undo() },
            chip("Redo") { edit.redo() },
            chip("☑ List") { edit.check() },
            chip("Date") { edit.insert(DateFormat.getDateTimeInstance().format(Date())) },
            chip("+ Page") { addPage() }
        )
        tools.addView(row(adds + marks + extras), LinearLayout.LayoutParams(-1, rowH))
    }

    private fun toggleTools() {
        toolsOpen = !toolsOpen
        tools.visibility = if (toolsOpen) View.VISIBLE else View.GONE
        if (toolsOpen) {
            showSize(edit.sizeHere())
            refresh()
        }
        fit()
    }

    // Sets the paper's height and keeps it on screen, above the keyboard while writing
    private fun fit() {
        val bottom = if (focused) (areaH * 0.52f).toInt() else areaH
        val want = sheetH + if (toolsOpen) rowH * 3 else 0
        paperH = minOf(want, bottom - 7 * cell)
        sheet.layoutParams.height = paperH
        sheet.requestLayout()
        spot.height = height
        place(minOf(restY, bottom - height).coerceAtLeast(0))
    }

    fun open() {
        sheet.orientation = LinearLayout.VERTICAL
        sheet.background = GradientDrawable().apply {
            setColor(0xFFFFFFFF.toInt())
            setStroke(dp(1), 0xFFDDDDDD.toInt())
        }
        // The middle of the top row is left empty for his legs
        val head = LinearLayout(context)
        val gap = View(context)
        head.addView(button("✕") { onFold() }, LinearLayout.LayoutParams(dp(40), dp(34)))
        head.addView(button("Aa") { toggleTools() }, LinearLayout.LayoutParams(dp(40), dp(34)))
        head.addView(gap, LinearLayout.LayoutParams(0, dp(34), 1f))
        head.addView(button("⤢") {
            save()
            onFull(id, num)
        }, LinearLayout.LayoutParams(dp(40), dp(34)))
        sheet.addView(head)

        val bar = LinearLayout(context)
        bar.gravity = Gravity.CENTER_VERTICAL
        title.apply {
            textSize = 15f
            setTextColor(0xFF000000.toInt())
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(12), 0, 0, 0)
        }
        pages.apply {
            textSize = 12f
            setTextColor(0xFF000000.toInt())
        }
        bar.addView(title, LinearLayout.LayoutParams(0, dp(32), 1f))
        bar.addView(button("‹") { turn(-1) }, LinearLayout.LayoutParams(dp(36), dp(32)))
        bar.addView(pages)
        bar.addView(button("›") { turn(1) }, LinearLayout.LayoutParams(dp(36), dp(32)))
        sheet.addView(bar)

        val font = store.note(id).font
        edit.apply {
            withTange = true
            current = font
            setTextColor(0xFF000000.toInt())
            setHintTextColor(0x66000000)
            setPadding(dp(12), dp(4), dp(12), dp(12))
            imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
            changed = { later() }
            cursorChanged = { watch() }
            edited = { at, removed, added ->
                layer.boxes.forEach {
                    if (it.anchor >= at + removed) it.anchor += added - removed
                    else if (it.anchor > at) it.anchor = at
                }
            }
            onRun = { at ->
                val command = parseCommand(lineAt(at))
                if (command?.name == "calc") calculate(command.arg)?.let { answer(at, it) }
                else Toast.makeText(context, "Open the full app to run this", Toast.LENGTH_SHORT).show()
            }
        }
        var downX = 0f
        var downY = 0f
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        edit.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                downX = e.rawX
                downY = e.rawY
                layer.deselect()
            }
            // A tap starts writing, a swipe only scrolls
            if (e.actionMasked == MotionEvent.ACTION_UP && !focused &&
                hypot(e.rawX - downX, e.rawY - downY) <= slop
            ) wake()
            false
        }
        layer.onChange = { box -> pick(box.tnote == 0L, box) }
        layer.onOpen = { note, page ->
            save()
            onFull(note, page)
        }
        // The boxes sit on top of the writing
        val area = FrameLayout(context)
        area.addView(edit, FrameLayout.LayoutParams(-1, -1))
        area.addView(layer, FrameLayout.LayoutParams(-1, -1))
        sheet.addView(area, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        buildTools()
        sheet.addView(tools, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT))

        root.addView(sheet, FrameLayout.LayoutParams(width, paperH).apply { topMargin = 7 * cell })
        root.addView(holder, FrameLayout.LayoutParams(11 * cell, 10 * cell, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        drags(holder, true)
        drags(gap, false)

        load(store.pageCount(id))
        edit.setSelection(edit.length())
        spot.x = x
        spot.y = restY
        windows.addView(root, spot)
        TangeLink.loadPaper = { reload() }
    }

    private fun drags(view: View, pets: Boolean) {
        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        view.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = spot.x
                    startY = spot.y
                    touchX = e.rawX
                    touchY = e.rawY
                    moved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - touchX
                    val dy = e.rawY - touchY
                    if (hypot(dx, dy) > slop) moved = true
                    if (moved) {
                        x = (startX + dx.toInt()).coerceIn(0, (areaW - width).coerceAtLeast(0))
                        restY = (startY + dy.toInt()).coerceIn(0, (areaH - height).coerceAtLeast(0))
                        place(restY)
                        holder.look(if (dx > slop) 1 else if (dx < -slop) -1 else 0, if (dy > slop) 1 else if (dy < -slop) -1 else 0)
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    holder.look(0, 0)
                    if (!moved && pets) holder.pet()
                }
            }
            true
        }
    }

    private fun place(y: Int) {
        spot.x = x
        spot.y = y
        windows.updateViewLayout(root, spot)
    }

    // Takes the keyboard, and moves up out of its way
    private fun wake() {
        TangeLink.saveApp?.invoke()
        focused = true
        spot.flags = baseFlags
        fit()
        edit.postDelayed({
            edit.requestFocus()
            keyboard.showSoftInput(edit, 0)
        }, 200)
    }

    private fun rest() {
        if (!focused) return
        focused = false
        keyboard.hideSoftInputFromWindow(root.windowToken, 0)
        edit.clearFocus()
        spot.flags = baseFlags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        fit()
        save()
    }

    // His eyes follow what you write
    private fun watch() {
        val layout = edit.layout ?: return
        if (!focused || edit.width == 0) return
        val at = edit.selectionStart.coerceIn(0, edit.length())
        val where = (edit.totalPaddingLeft + layout.getPrimaryHorizontal(at)) / edit.width
        holder.look(if (where < 0.35f) -1 else if (where > 0.65f) 1 else 0, 1)
        holder.removeCallbacks(lookAway)
        holder.postDelayed(lookAway, 4000)
    }

    private fun label() {
        title.text = store.note(id).title.ifBlank { "Tange's Note" }
        pages.text = "$num/${store.pageCount(id)}"
    }

    private fun load(n: Int) {
        val page = store.page(id, n)
        num = n
        uid = page.uid
        layer.show(uid)
        edit.load(page.text, page.spans, store.note(id).font)
        label()
    }

    private fun turn(step: Int) {
        save()
        val next = num + step
        if (next in 1..store.pageCount(id)) load(next)
    }

    // The note changed in the app
    private fun reload() {
        if (dirty) return
        val n = store.pageNum(uid).takeIf { it > 0 } ?: store.pageCount(id)
        val page = store.page(id, n)
        num = n
        if (page.uid != uid || page.text != edit.text.toString() || page.spans != edit.encode()) {
            val at = edit.selectionStart
            load(n)
            edit.setSelection(at.coerceIn(0, edit.length()))
        } else {
            layer.show(uid)
            label()
        }
    }

    private fun later() {
        dirty = true
        edit.removeCallbacks(saver)
        edit.postDelayed(saver, 500)
    }

    private fun save() {
        edit.removeCallbacks(saver)
        if (!dirty) return
        val n = store.pageNum(uid)
        if (n > 0) {
            store.save(id, store.note(id).title, n, edit.text.toString(), edit.encode())
            layer.boxes.forEach { store.moveBox(it) }
        }
        dirty = false
        TangeLink.loadApp?.invoke()
    }

    fun close() {
        save()
        TangeLink.loadPaper = null
        TangePick.onLink = null
        TangePick.onImage = null
        TangePick.onDone = null
        keyboard.hideSoftInputFromWindow(root.windowToken, 0)
        windows.removeView(root)
        store.close()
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
    private var paper: TangePaper? = null
    // True while the small Tange is on screen (not holding the paper)
    private var floating = false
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
                tange?.let { if (floating && it.side != TangeSide.FREE) stick(it.side) }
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
        var lastTap = 0L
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
                            val tapped = e.actionMasked == MotionEvent.ACTION_UP
                            if (tapped && e.eventTime - lastTap < 350) {
                                // Double tap: he brings the paper
                                lastTap = 0L
                                comeToMiddle()
                            } else {
                                // A tap pets him
                                if (tapped) {
                                    view.pet()
                                    lastTap = e.eventTime
                                }
                                if (from == TangeSide.FREE) fall() else stick(from)
                            }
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
        floating = true
        out = true
        fall()
    }

    private fun noteId(): Long {
        val id = getSharedPreferences("ui", Context.MODE_PRIVATE).getLong("tangeNote", 0L)
        val store = NoteStore(applicationContext)
        val there = id > 0 && store.exists(id)
        store.close()
        return if (there) id else 0L
    }

    private fun comeToMiddle() {
        val view = tange ?: return
        if (noteId() == 0L) {
            Toast.makeText(this, "Write run/ Tange in a note first", Toast.LENGTH_SHORT).show()
            stick(view.side)
            return
        }
        halt()
        pop()
        val fromX = px
        val fromY = py
        val toX = maxX() / 2
        val toY = maxY() / 2
        var step = 0
        handler.post(object : Runnable {
            override fun run() {
                step++
                val left = 1f - step / 14f
                val t = 1f - left * left
                px = fromX + (toX - fromX) * t
                py = fromY + (toY - fromY) * t
                move()
                if (step < 14) handler.postDelayed(this, 16) else openPaper()
            }
        })
    }

    private fun openPaper() {
        val view = tange ?: return
        val id = noteId()
        if (id == 0L || paper != null) return
        TangeLink.saveApp?.invoke()
        windows.removeView(view)
        floating = false
        paper = TangePaper(this, id, areaW, areaH, { fold() }) { note, page ->
            fold()
            startActivity(
                Intent(this, MainActivity::class.java)
                    .putExtra("note", note)
                    .putExtra("page", page)
                    .addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP
                    )
            )
        }.also { it.open() }
    }

    // Puts the paper away
    private fun fold() {
        val view = tange ?: return
        paper?.close() ?: return
        paper = null
        px = px.coerceIn(0f, maxX())
        spot.x = px.roundToInt()
        spot.y = py.roundToInt()
        windows.addView(view, spot)
        floating = true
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
        if (!floating) return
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
        paper?.close()
        paper = null
        if (floating) tange?.let { windows.removeView(it) }
        floating = false
        tange = null
        probe?.let { windows.removeView(it) }
        probe = null
        out = false
        super.onDestroy()
    }
}
