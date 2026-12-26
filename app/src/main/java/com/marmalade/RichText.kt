package com.marmalade

import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.text.*
import android.text.style.BackgroundColorSpan
import android.text.style.MetricAffectingSpan
import android.view.Gravity
import android.widget.EditText

const val FONT_MASK = 3
const val BOLD = 4
const val ITALIC = 8
const val UNDER = 16
const val STRIKE = 32
const val MARK_MASK = 7 shl 6
val MARKS = intArrayOf(0, 0x80FFD60A.toInt(), 0x80FF8A3D.toInt(), 0x8034C759.toInt(), 0x80FF5C8A.toInt())

fun loadFaces(context: Context): List<Typeface> {
    imageDir = java.io.File(context.filesDir, "images")
    val fallback = listOf(Typeface.SANS_SERIF, Typeface.SERIF, Typeface.MONOSPACE)
    return SLOTS.mapIndexed { i, slot ->
        val custom = fontFile(context, slot)
        runCatching {
            if (custom.exists()) Typeface.createFromFile(custom)
            else Typeface.createFromAsset(context.assets, "fonts/$slot.ttf")
        }.getOrDefault(fallback[i])
    }
}

private interface Mine

private class Look(val face: Typeface, val f: Int) : MetricAffectingSpan(), Mine {
    private fun apply(p: TextPaint) {
        p.typeface = face
        p.isFakeBoldText = f and BOLD != 0
        p.textSkewX = if (f and ITALIC != 0) -0.25f else 0f
        p.isUnderlineText = f and UNDER != 0
        p.isStrikeThruText = f and STRIKE != 0
    }
    override fun updateDrawState(p: TextPaint) = apply(p)
    override fun updateMeasureState(p: TextPaint) = apply(p)
}

private class Mark(color: Int) : BackgroundColorSpan(color), Mine

private class Picture(d: android.graphics.drawable.Drawable) : android.text.style.ImageSpan(d), Mine

fun decode(spans: String, length: Int, defaultFont: Int): MutableList<Int> {
    val out = ArrayList<Int>(length)
    spans.split(';').filter { it.isNotEmpty() }.forEach {
        val (n, f) = it.split(':')
        repeat(n.toInt()) { out.add(f.toInt()) }
    }
    while (out.size < length) out.add(defaultFont)
    while (out.size > length) out.removeAt(out.lastIndex)
    return out
}

fun encodeFormats(formats: List<Int>) = buildString {
    var start = 0
    for (i in 1..formats.size) {
        if (i == formats.size || formats[i] != formats[start]) {
            append("${i - start}:${formats[start]};")
            start = i
        }
    }
}

class Replaced(val text: String, val formats: List<Int>, val hits: List<Int>)

fun replaceAll(text: String, formats: List<Int>, find: String, value: String): Replaced {
    val out = StringBuilder()
    val styles = ArrayList<Int>()
    val hits = ArrayList<Int>()
    var i = 0
    while (true) {
        val at = text.indexOf(find, i, true)
        if (at < 0) break
        out.append(text.substring(i, at))
        styles.addAll(formats.subList(i, at))
        out.append(value)
        repeat(value.length) { styles.add(formats[at]) }
        hits.add(at)
        i = at + find.length
    }
    out.append(text.substring(i))
    styles.addAll(formats.subList(i, formats.size))
    return Replaced(out.toString(), styles, hits)
}

fun paint(e: Spannable, formats: List<Int>, faces: List<Typeface>, from: Int, to: Int) {
    e.getSpans(from, to, Mine::class.java).forEach { e.removeSpan(it) }
    var a = from
    while (a < to) {
        if (e[a] == '\n') { a++; continue }
        val f = formats[a]
        var b = a + 1
        while (e[a] != '\uFFFC' && b < to && formats[b] == f && e[b] != '\n' && e[b] != '\uFFFC') b++
        e.setSpan(Look(faces[f and FONT_MASK], f), a, b, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        val mark = (f and MARK_MASK) shr 6
        if (mark > 0) e.setSpan(Mark(MARKS[mark]), a, b, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (e[a] == '\uFFFC') imageSpanDrawable(f shr 9)?.let {
            e.setSpan(Picture(it), a, b, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        a = b
    }
}

private data class Snap(val text: String, val formats: List<Int>, val cursor: Int)

class RichEditText(context: Context) : EditText(context) {
    companion object {
        var clipText = ""
        var clipFormats = listOf<Int>()
    }

    val faces = loadFaces(context)
    private val formats = ArrayList<Int>()
    private val undos = ArrayList<Snap>()
    private val redos = ArrayList<Snap>()
    private var loading = false
    private var lastSnap = 0L
    var current = 0
    var changed: () -> Unit = {}
    var edited: (at: Int, removed: Int, added: Int) -> Unit = { _, _, _ -> }
    var moved: (() -> Unit)? = null

    init {
        background = null
        gravity = Gravity.TOP or Gravity.START
        textSize = 17f
        typeface = faces[0]
        setPadding(48, 16, 48, 48)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        hint = "Start writing..."
        filters = arrayOf<InputFilter>(InputFilter.LengthFilter(MAX_CHARS))
        addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> post { moved?.invoke() } }
        addTextChangedListener(object : TextWatcher {
            private var removed = ""
            private var from = 0
            private var to = 0

            override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {
                removed = s.substring(start, start + count)
                val now = System.currentTimeMillis()
                if (!loading && now - lastSnap > 800) { remember(); lastSnap = now }
            }

            override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) {
                if (loading) return
                val added = s.substring(start, start + count)
                val p = removed.commonPrefixWith(added).length
                val max = minOf(removed.length, added.length) - p
                val q = minOf(removed.commonSuffixWith(added).length, max)
                val gone = removed.length - p - q
                val new = added.length - p - q
                if (gone > 0) formats.subList(start + p, start + p + gone).clear()
                if (new > 0) formats.addAll(start + p, List(new) { current })
                edited(start + p, gone, new)
                from = start
                to = start + count
            }

            override fun afterTextChanged(s: Editable) {
                if (loading) return
                redraw(from, to)
                changed()
            }
        })
    }

    // Keeps formatting and pictures when copying inside the app
    override fun onTextContextMenuItem(id: Int): Boolean {
        val a = minOf(selectionStart, selectionEnd).coerceAtLeast(0)
        val b = maxOf(selectionStart, selectionEnd).coerceAtLeast(0)
        if ((id == android.R.id.copy || id == android.R.id.cut) && b > a) {
            clipText = text.toString().substring(a, b)
            clipFormats = formats.subList(a, b).toList()
        }
        if (id == android.R.id.paste || id == android.R.id.pasteAsPlainText) {
            val clip = context.getSystemService(ClipboardManager::class.java).primaryClip
            val pasted = clip?.getItemAt(0)?.coerceToText(context)?.toString()
            if (clipText.isNotEmpty() && pasted == clipText && length() - (b - a) + clipText.length <= MAX_CHARS) {
                remember()
                editableText.replace(a, b, clipText)
                clipFormats.forEachIndexed { i, f -> formats[a + i] = f }
                redraw(a, a + clipText.length)
                setSelection(a + clipText.length)
                changed()
                return true
            }
        }
        return super.onTextContextMenuItem(id)
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        moved?.invoke()
    }

    private fun redraw(from: Int, to: Int) {
        val e = editableText
        val a = TextUtils.lastIndexOf(e, '\n', from.coerceAtMost(e.length) - 1) + 1
        var b = TextUtils.indexOf(e, '\n', to.coerceAtMost(e.length))
        if (b < 0) b = e.length
        paint(e, formats, faces, a, b)
    }

    private fun put(value: String) {
        val styled = SpannableStringBuilder(value)
        paint(styled, formats, faces, 0, styled.length)
        setText(styled)
        post { moved?.invoke() }
    }

    private fun snap() = Snap(text.toString(), formats.toList(), selectionStart.coerceAtLeast(0))

    private fun remember() {
        undos.add(snap())
        if (undos.size > 50) undos.removeAt(0)
        redos.clear()
    }

    private fun restore(from: ArrayList<Snap>, to: ArrayList<Snap>) {
        if (from.isEmpty()) return
        val old = text.toString()
        to.add(snap())
        val s = from.removeAt(from.lastIndex)
        val p = old.commonPrefixWith(s.text).length
        val q = minOf(old.commonSuffixWith(s.text).length, minOf(old.length, s.text.length) - p)
        edited(p, old.length - p - q, s.text.length - p - q)
        loading = true
        formats.clear()
        formats.addAll(s.formats)
        put(s.text)
        setSelection(s.cursor.coerceAtMost(length()))
        loading = false
        lastSnap = 0
        changed()
    }

    fun undo() = restore(undos, redos)
    fun redo() = restore(redos, undos)

    fun load(value: String, spans: String, defaultFont: Int) {
        loading = true
        formats.clear()
        formats.addAll(decode(spans, value.length, defaultFont))
        put(value)
        scrollTo(0, 0)
        undos.clear()
        redos.clear()
        loading = false
    }

    fun encode() = encodeFormats(formats)

    fun style(mask: Int, value: Int) {
        current = (current and mask.inv()) or value
        val a = minOf(selectionStart, selectionEnd)
        val b = maxOf(selectionStart, selectionEnd)
        if (a >= 0 && b > a) {
            remember()
            for (i in a until b) formats[i] = (formats[i] and mask.inv()) or value
            redraw(a, b)
            changed()
        }
    }

    fun toggle(bit: Int) {
        val a = minOf(selectionStart, selectionEnd)
        val b = maxOf(selectionStart, selectionEnd)
        val on = if (a >= 0 && b > a) (a until b).all { formats[it] and bit != 0 } else current and bit != 0
        style(bit, if (on) 0 else bit)
    }

    fun insert(value: String) {
        val a = minOf(selectionStart, selectionEnd).coerceAtLeast(0)
        val b = maxOf(selectionStart, selectionEnd).coerceAtLeast(0)
        editableText.replace(a, b, value)
    }

    fun select(a: Int, b: Int) {
        post {
            if (b <= length()) {
                requestFocus()
                setSelection(a, b)
                bringPointIntoView(a)
            }
        }
    }

    // Replaces the selected match, keeping its style
    fun swap(find: String, value: String) {
        val a = minOf(selectionStart, selectionEnd)
        val b = maxOf(selectionStart, selectionEnd)
        if (a < 0 || !text.toString().substring(a, b).equals(find, true)) return
        if (length() - (b - a) + value.length > MAX_CHARS) return
        val style = formats[a]
        editableText.replace(a, b, value)
        for (i in a until a + value.length) formats[i] = style
        redraw(a, a + value.length)
        setSelection(a + value.length)
        changed()
    }

    fun check() {
        val at = selectionStart.coerceAtLeast(0)
        val line = text.toString().lastIndexOf('\n', at - 1) + 1
        val rest = text.toString().substring(line)
        when {
            rest.startsWith("☐ ") -> editableText.replace(line, line + 1, "☑")
            rest.startsWith("☑ ") -> editableText.delete(line, line + 2)
            else -> editableText.insert(line, "☐ ")
        }
    }

    fun lineY(anchor: Int): Int {
        val l = layout ?: return 0
        return l.getLineTop(l.getLineForOffset(anchor.coerceIn(0, length()))) + totalPaddingTop - scrollY
    }

    fun anchorAt(y: Int): Int {
        val l = layout ?: return 0
        return l.getLineStart(l.getLineForVertical(y + scrollY - totalPaddingTop))
    }

    // code = first word number * 10 + how many words
    fun jumpTo(code: Int) = post {
        val all = words(text.toString())
        val first = all.getOrNull(code / 10 - 1) ?: return@post
        val last = all.getOrNull(code / 10 + code % 10 - 2) ?: first
        requestFocus()
        setSelection(first.range.first, last.range.last + 1)
    }
}

private val WORD = Regex("[\\p{L}\\p{M}\\p{N}]+(['’\\-][\\p{L}\\p{M}\\p{N}]+)*")

fun words(s: String) = WORD.findAll(s).toList()

fun locate(text: String, phrase: String, old: Int): Int {
    val all = words(text).map { it.value }
    val find = words(phrase).map { it.value }
    if (find.isEmpty()) return 0
    return (0..all.size - find.size)
        .filter { all.subList(it, it + find.size) == find }
        .minByOrNull { kotlin.math.abs(it + 1 - old) }?.plus(1) ?: 0
}
