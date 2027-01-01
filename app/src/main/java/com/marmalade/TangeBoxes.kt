package com.marmalade

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewTreeObserver
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

private const val GRAPHITE = 0xFF3C3C42.toInt()
private const val PAPER = 0xFFFBF8F0.toInt()
private const val GLUE = 0xFFBFE6F7.toInt()

// The pencil boxes that sit on Tange's paper
class TangeBoxLayer(
    context: Context,
    private val store: NoteStore,
    private val noteId: Long,
    private val edit: RichEditText
) : FrameLayout(context) {

    var boxes: List<LinkBox> = emptyList()
        private set
    var onChange: (LinkBox) -> Unit = {}
    var onOpen: (Long, Int) -> Unit = { _, _ -> }

    private var pageUid = 0L
    private val d = resources.displayMetrics.density
    private val margin = 16 * d
    private val prefs = context.getSharedPreferences("boxes", Context.MODE_PRIVATE)

    private val follow = ViewTreeObserver.OnPreDrawListener {
        for (i in 0 until childCount) (getChildAt(i) as BoxView).place()
        true
    }

    init {
        imageDir = File(context.filesDir, "images")
        clipChildren = false
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnPreDrawListener(follow)
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnPreDrawListener(follow)
        super.onDetachedFromWindow()
    }

    fun show(uid: Long) {
        pageUid = uid
        boxes = store.boxes(uid)
        removeAllViews()
        boxes.forEach { addView(BoxView(it), LayoutParams(1, 1)) }
    }

    fun deselect() {
        for (i in 0 until childCount) (getChildAt(i) as BoxView).choose(false)
    }

    // A new box lands in the middle of what you can see
    fun add(tnote: Long, tpage: Long, word: String, idx: Int) {
        val anchor = edit.anchorAt(edit.scrollY + edit.height / 3)
        store.addBox(noteId, pageUid, tnote, tpage, word, idx, anchor)
        show(pageUid)
    }

    fun replace(old: LinkBox, tnote: Long, tpage: Long, word: String, idx: Int) {
        store.addBox(noteId, pageUid, tnote, tpage, word, idx, old.anchor)
        val made = store.boxes(pageUid).maxByOrNull { it.id } ?: return
        made.x = old.x
        made.dy = old.dy
        store.moveBox(made)
        prefs.edit()
            .putFloat("w${made.id}", prefs.getFloat("w${old.id}", if (old.tnote == 0L) 200f else 240f))
            .putFloat("h${made.id}", prefs.getFloat("h${old.id}", 104f))
            .apply()
        remove(old)
    }

    private fun remove(box: LinkBox) {
        store.writableDatabase.execSQL("DELETE FROM boxes WHERE id = ?", arrayOf<Any>(box.id))
        show(pageUid)
    }

    @SuppressLint("ViewConstructor", "ClickableViewAccessibility")
    private inner class BoxView(val box: LinkBox) : View(context) {
        private val isImage = box.tnote == 0L
        private val photo = if (isImage) loadImage(box.idx) else null
        private val ratio = photo?.let { it.height.toFloat() / it.width } ?: 1f
        private var bw = prefs.getFloat("w${box.id}", if (isImage) 200f else 240f)
        private var bh = prefs.getFloat("h${box.id}", 104f)
        private var collapsed = prefs.getBoolean("c${box.id}", false)
        private var active = false
        private var flipped = false
        private var cache: Bitmap? = null
        private var backTitle = ""
        private var backWhere = ""

        // 0 = stuck down, 1 = peeled off
        private var lift = 0f
        private var anim: ValueAnimator? = null
        private var ignored = false

        // While dragging, the box follows the finger instead of its saved place
        private var held = false
        private var px = 0f
        private var py = 0f

        private var downX = 0f
        private var downY = 0f
        private var startX = 0f
        private var startY = 0f
        private var startW = 0f
        private var startH = 0f
        private var corner = -1
        private var moved = false
        private var lastTap = 0L
        private val slop = ViewConfiguration.get(context).scaledTouchSlop
        private val brush = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        init {
            setLayerType(LAYER_TYPE_SOFTWARE, null)
            cameraDistance = 4000 * d
        }

        override fun onDetachedFromWindow() {
            anim?.cancel()
            super.onDetachedFromWindow()
        }

        private fun size(): Pair<Float, Float> {
            if (collapsed) return 52 * d to 36 * d
            val area = this@TangeBoxLayer.width / d
            val (wide, tall) = boxSize(isImage, bw, bh, ratio, area)
            val fitted = if (area > 0) minOf(wide, area) else wide
            return fitted * d to (if (isImage) fitted * ratio else tall) * d
        }

        fun place() {
            val (w, h) = size()
            val wantW = (w + 2 * margin).roundToInt()
            val wantH = (h + 2 * margin).roundToInt()
            val lp = layoutParams
            if (lp.width != wantW || lp.height != wantH) {
                lp.width = wantW
                lp.height = wantH
                layoutParams = lp
            }
            if (!held) {
                px = box.x * (this@TangeBoxLayer.width - w).coerceAtLeast(0f)
                py = edit.lineY(box.anchor).toFloat() + box.dy * d - edit.scrollY
            }
            translationX = px - margin
            translationY = py - margin - 10 * d * lift
        }

        fun choose(value: Boolean) {
            if (active == value) return
            active = value
            peel(value)
        }

        // Peels off, turns over, and sticks back down
        private fun peel(toBack: Boolean) {
            anim?.cancel()
            if (toBack && !isImage) readBack()
            val run = ValueAnimator.ofFloat(0f, 1f)
            run.duration = 650
            run.interpolator = LinearInterpolator()
            run.addUpdateListener {
                val t = it.animatedValue as Float
                lift = when {
                    t < 0.3f -> t / 0.3f
                    t < 0.7f -> 1f
                    else -> ((1f - t) / 0.3f).coerceAtLeast(0f)
                }
                val turn = ((t - 0.3f) / 0.4f).coerceIn(0f, 1f)
                if (turn >= 0.5f) flipped = toBack
                rotationY = if (turn < 0.5f) turn * 180f else (turn - 1f) * 180f
                // A little press as it sticks back
                val press = if (t > 0.85f) sin((t - 0.85f) / 0.15f * PI.toFloat()) * 0.04f else 0f
                val scale = 1f + 0.07f * lift - press
                scaleX = scale
                scaleY = scale
                rotation = -3f * lift
                invalidate()
            }
            anim = run
            run.start()
        }

        private fun readBack() {
            val page = if (box.tpage == 0L) 1 else store.pageNum(box.tpage)
            backTitle = store.note(box.tnote).title.ifBlank { "Untitled" }
            val number = if (box.word.isEmpty()) 0
            else locate(store.page(box.tnote, maxOf(page, 1)).text, box.word, box.idx)
            val where = if (box.tpage == 0L) "Whole note" else "Page $page"
            backWhere = if (number > 0) "$where · word $number" else where
        }

        private fun dotSize(): Float {
            val small = minOf(width - 2 * margin, height - 2 * margin)
            return minOf(13 * d, small * 0.2f)
        }

        // The glue dots sit inside the corners of the paper
        private fun corners(): List<PointF> {
            val inset = dotSize() + 4 * d
            val l = margin + inset
            val t = margin + inset
            val r = width - margin - inset
            val b = height - margin - inset
            return listOf(PointF(l, t), PointF(r, t), PointF(l, b), PointF(r, b))
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val inside = e.x in margin..(width - margin) && e.y in margin..(height - margin)
                    if (!inside) return false
                    parent.requestDisallowInterceptTouchEvent(true)
                    ignored = anim?.isRunning == true
                    if (ignored) return true
                    corner = if (active) {
                        corners().indexOfFirst { hypot(e.x - it.x, e.y - it.y) <= dotSize() + 5 * d }
                    } else -1
                    downX = e.rawX
                    downY = e.rawY
                    startX = px
                    startY = py
                    val (w, h) = size()
                    startW = w
                    startH = h
                    moved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (ignored) return true
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!moved && hypot(dx, dy) > slop) moved = true
                    if (!moved || collapsed) return true
                    held = true
                    if (corner >= 0) resize(dx, dy) else {
                        px = (startX + dx).coerceIn(0f, (this@TangeBoxLayer.width - startW).coerceAtLeast(0f))
                        py = startY + dy
                    }
                    place()
                }
                MotionEvent.ACTION_UP -> {
                    if (ignored) return true
                    if (held) commit() else if (!moved) tap(e.eventTime)
                }
                MotionEvent.ACTION_CANCEL -> if (held) commit()
            }
            return true
        }

        private fun resize(dx: Float, dy: Float) {
            val fromLeft = corner == 0 || corner == 2
            val fromTop = corner == 0 || corner == 1
            val widest = minOf(360f, this@TangeBoxLayer.width / d)
            bw = ((startW + if (fromLeft) -dx else dx) / d)
                .coerceIn(if (isImage) 80f else minOf(180f, widest), widest)
            if (!isImage) bh = ((startH + if (fromTop) -dy else dy) / d).coerceIn(104f, 300f)
            val (w, h) = size()
            px = if (fromLeft) startX + startW - w else startX
            py = if (fromTop) startY + startH - h else startY
            invalidate()
        }

        private fun commit() {
            val (w, _) = size()
            val room = (this@TangeBoxLayer.width - w).coerceAtLeast(0f)
            px = px.coerceIn(0f, room)
            val top = (py + edit.scrollY).coerceAtLeast(0f)
            box.x = if (room > 0) px / room else 0f
            box.anchor = edit.anchorAt(top.roundToInt())
            box.dy = (top - edit.lineY(box.anchor).toFloat()) / d
            store.moveBox(box)
            prefs.edit().putFloat("w${box.id}", bw).putFloat("h${box.id}", bh).apply()
            held = false
            cache = null
            invalidate()
        }

        private fun tap(time: Long) {
            if (collapsed) {
                collapsed = false
                prefs.edit().putBoolean("c${box.id}", false).apply()
                cache = null
                invalidate()
                return
            }
            when (corner) {
                0 -> remove(box)
                1 -> onChange(box)
                2 -> if (!isImage) {
                    val page = if (box.tpage == 0L) 1 else store.pageNum(box.tpage)
                    onOpen(box.tnote, page)
                }
                3 -> choose(false)
                else -> {
                    if (time - lastTap < 350) {
                        val show = !active
                        if (show) deselect()
                        choose(show)
                        lastTap = 0L
                    } else lastTap = time
                }
            }
        }

        // A hand-drawn line: slightly wobbly, the same every time for this box
        private fun sketch(c: Canvas, r: RectF, seed: Long, alpha: Int) {
            val random = Random(seed)
            fun j() = (random.nextFloat() - 0.5f) * 2.5f * d
            val path = Path()
            path.moveTo(r.left + j(), r.top + j())
            path.quadTo(r.centerX(), r.top + j() * 2, r.right + j(), r.top + j())
            path.quadTo(r.right + j() * 2, r.centerY(), r.right + j(), r.bottom + j())
            path.quadTo(r.centerX(), r.bottom + j() * 2, r.left + j(), r.bottom + j())
            path.quadTo(r.left + j() * 2, r.centerY(), r.left + j(), r.top - 2 * d)
            val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.2f * d
                color = GRAPHITE
                this.alpha = alpha
            }
            c.drawPath(path, line)
        }

        // Rubs tiny specks out, so letters look like pencil on paper
        private fun grain(c: Canvas, w: Int, h: Int) {
            val random = Random(box.id)
            val eraser = Paint().apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
                color = 0x90000000.toInt()
            }
            repeat(w * h / 14) {
                c.drawPoint(random.nextInt(w).toFloat(), random.nextInt(h).toFloat(), eraser)
            }
        }

        // Clear in the middle, hazier and lighter toward the border
        private fun lens(w: Int, h: Int): Bitmap {
            val page = if (box.tpage == 0L) 1 else store.pageNum(box.tpage)
            val text = store.page(box.tnote, page).text
            val number = if (box.word.isEmpty()) 0 else locate(text, box.word, box.idx)
            val all = words(text).map { it.value }
            val at = number - 1
            val length = words(box.word).size
            fun part(from: Int, to: Int) =
                all.subList(from.coerceIn(0, all.size), to.coerceIn(0, all.size)).joinToString(" ")
            val main = if (number > 0) box.word else store.note(box.tnote).title.ifBlank { "Untitled" }
            val above = if (number > 0) part(at - 7, at - 2) else if (box.tpage == 0L) "Whole note" else "Page $page"
            val before = if (number > 0) part(at - 2, at) else ""
            val after = if (number > 0) part(at + length, at + length + 2) else ""
            val below = if (number > 0) part(at + length + 2, at + length + 7) else part(0, 6)

            val sharp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(sharp)
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = edit.faces[1]
                color = GRAPHITE
                textAlign = Paint.Align.CENTER
                textSize = minOf(h * 0.14f, 16 * d)
            }
            c.drawText(above, w / 2f, h * 0.24f, p)
            c.drawText(below, w / 2f, h * 0.86f, p)
            p.textSize = minOf(h * 0.24f, 28 * d)
            p.isFakeBoldText = true
            if (p.measureText(main) > w * 0.8f) p.textSize *= w * 0.8f / p.measureText(main)
            val half = p.measureText(main) / 2
            c.drawText(main, w / 2f, h * 0.59f, p)
            p.isFakeBoldText = false
            p.textSize = minOf(h * 0.17f, 19 * d)
            p.textAlign = Paint.Align.RIGHT
            c.drawText(before, w / 2f - half - 6 * d, h * 0.58f, p)
            p.textAlign = Paint.Align.LEFT
            c.drawText(after, w / 2f + half + 6 * d, h * 0.58f, p)
            grain(c, w, h)

            val small = Bitmap.createScaledBitmap(sharp, maxOf(w / 5, 1), maxOf(h / 5, 1), true)
            val blur = Bitmap.createScaledBitmap(small, w, h, true).copy(Bitmap.Config.ARGB_8888, true)
            val fade = RadialGradient(
                0f, 0f, 1f, intArrayOf(-0x1000000, -0x1000000, 0), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP
            )
            fade.setLocalMatrix(Matrix().apply { setScale(w * 0.55f, h * 0.75f); postTranslate(w / 2f, h / 2f) })
            val mask = Paint().apply { shader = fade }
            mask.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), mask)
            mask.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
            val soft = Canvas(blur)
            soft.drawRect(0f, 0f, w.toFloat(), h.toFloat(), mask)
            soft.drawBitmap(sharp, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) })
            return blur
        }

        // Redraws the photo with slanted colored pencil strokes
        private fun crayon(source: Bitmap, w: Int, h: Int): Bitmap {
            val small = Bitmap.createScaledBitmap(source, w, h, true)
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(out)
            c.drawColor(PAPER)
            val random = Random(box.id)
            val step = maxOf((2.5f * d).toInt(), 3)
            val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                strokeWidth = 1.6f * d
                strokeCap = Paint.Cap.ROUND
            }
            for (yy in 0 until h step step) for (xx in 0 until w step step) {
                pen.color = small.getPixel(xx, yy)
                pen.alpha = 190
                val len = step * (1f + random.nextFloat())
                val ox = xx + random.nextFloat() * step
                val oy = yy + random.nextFloat() * step
                c.drawLine(ox - len, oy + len, ox + len, oy - len, pen)
            }
            // Darker sketched lines where the picture has edges
            fun light(color: Int) = (Color.red(color) * 3 + Color.green(color) * 6 + Color.blue(color)) / 10
            pen.color = GRAPHITE
            pen.alpha = 130
            pen.strokeWidth = d
            for (yy in 0 until h - step step 2) for (xx in 0 until w - step step 2) {
                val here = light(small.getPixel(xx, yy))
                val change = abs(here - light(small.getPixel(xx + step, yy))) +
                    abs(here - light(small.getPixel(xx, yy + step)))
                if (change > 70) c.drawLine(xx.toFloat(), yy + d, xx + d, yy.toFloat(), pen)
            }
            grain(c, w, h)
            return out
        }

        private fun label(c: Canvas, text: String, cx: Float, cy: Float, size: Float, bold: Boolean = false) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = GRAPHITE
                textSize = size
                textAlign = Paint.Align.CENTER
                typeface = edit.faces[1]
                isFakeBoldText = bold
            }
            c.drawText(text, cx, cy, p)
        }

        override fun onDraw(c: Canvas) {
            val r = RectF(margin, margin, width - margin, height - margin)
            if (r.width() < 8 || r.height() < 8) return

            // The lifted corner is cut away while peeling
            val s = lift * minOf(r.width(), r.height()) * 0.45f
            c.save()
            if (s > 1f) c.clipOutPath(Path().apply {
                moveTo(r.right - s, r.bottom + margin)
                lineTo(r.right - s, r.bottom)
                lineTo(r.right, r.bottom - s)
                lineTo(r.right + margin, r.bottom - s)
                lineTo(r.right + margin, r.bottom + margin)
                close()
            })
            face(c, r)
            c.restore()

            if (s > 1f) {
                val flap = Path().apply {
                    moveTo(r.right - s, r.bottom)
                    lineTo(r.right, r.bottom - s)
                    quadTo(r.right - s * 0.6f, r.bottom - s * 0.8f, r.right - s * 0.9f, r.bottom - s * 0.9f)
                    close()
                }
                brush.color = 0xFFE9E4D6.toInt()
                brush.setShadowLayer(5 * d, -2 * d, -2 * d, 0x50000000)
                c.drawPath(flap, brush)
                brush.clearShadowLayer()
            }

            if (active && lift == 0f && !collapsed) {
                val icons = listOf("✕", if (isImage) "🖼" else "🔗", if (isImage) "⤡" else "↗", "✔")
                val size = dotSize()
                corners().forEachIndexed { i, point ->
                    brush.color = GLUE
                    brush.setShadowLayer(3 * d, 0f, d, 0x40000000)
                    c.drawCircle(point.x, point.y, size, brush)
                    brush.clearShadowLayer()
                    label(c, icons[i], point.x, point.y + size * 0.38f, size, true)
                }
            }
        }

        private fun face(c: Canvas, r: RectF) {
            val w = r.width().toInt()
            val h = r.height().toInt()

            // The paper, with a shadow that grows as it lifts
            brush.color = PAPER
            brush.setShadowLayer((6 + 3 * lift) * d, 0f, (3 + 3 * lift) * d, 0x50000000)
            c.drawRect(r, brush)
            brush.clearShadowLayer()

            if (collapsed) {
                label(c, if (isImage) "Pic" else "Link", r.centerX(), r.centerY() + 5 * d, 14 * d)
                sketch(c, r, box.id, 220)
                return
            }

            if (flipped) {
                if (isImage) {
                    label(c, "Picture", r.centerX(), r.centerY() + 5 * d, 15 * d, true)
                } else {
                    label(c, backTitle, r.centerX(), r.top + h * 0.4f, 17 * d, true)
                    label(c, backWhere, r.centerX(), r.top + h * 0.62f, 13 * d)
                }
            } else if (isImage) {
                val inner = RectF(r).apply { inset(7 * d, 7 * d) }
                val source = photo
                if (source != null) {
                    // While resizing, the old drawing is stretched; it is redrawn on release
                    val art = cache ?: crayon(source, inner.width().toInt(), inner.height().toInt()).also { cache = it }
                    c.drawBitmap(art, null, inner, brush)
                }
                sketch(c, inner, box.id + 1, 200)
            } else {
                val art = cache?.takeIf { it.width == w && it.height == h } ?: lens(w, h).also { cache = it }
                c.drawBitmap(art, null, r, brush)
            }

            // Light glow along the border
            val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 8 * d
                color = Color.WHITE
                maskFilter = BlurMaskFilter(6 * d, BlurMaskFilter.Blur.NORMAL)
            }
            c.save()
            c.clipRect(r)
            c.drawRect(r, glow)
            c.restore()

            // Folded corner, shaded with pencil strokes
            val f = 18 * d
            val fold = Path().apply {
                moveTo(r.right - f, r.top)
                lineTo(r.right - f, r.top + f)
                lineTo(r.right, r.top + f)
                close()
            }
            brush.color = 0xFFE9E4D6.toInt()
            c.drawPath(fold, brush)
            brush.color = GRAPHITE
            brush.strokeWidth = d * 0.8f
            for (i in 1..3) {
                val s = i * f / 4
                c.drawLine(r.right - f + s, r.top + f, r.right - f, r.top + f - s, brush)
            }

            sketch(c, r, box.id, 220)
            sketch(c, r, box.id + 99, 110)
        }
    }
}
