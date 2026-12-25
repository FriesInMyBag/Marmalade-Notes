package com.marmalade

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

private data class Snap(val text: String, val formats: List<Int>, val cursor: Int)

class RichEditText(context: Context) : EditText(context) {
    private val faces = loadFaces(context)
    private val formats = ArrayList<Int>() // one style per character
    private val undos = ArrayList<Snap>()
    private val redos = ArrayList<Snap>()
    private var loading = false
    private var lastSnap = 0L
    var current = 0 // style for the next typed text
    var changed: () -> Unit = {}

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
        addTextChangedListener(object : TextWatcher {
            private var removed = ""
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
                repeat(removed.length - p - q) { formats.removeAt(start + p) }
                repeat(added.length - p - q) { formats.add(start + p, current) }
            }

            override fun afterTextChanged(s: Editable) {
                if (loading) return
                render()
                changed()
            }
        })
    }

    private fun snap() = Snap(text.toString(), formats.toList(), selectionStart.coerceAtLeast(0))

    private fun remember() {
        undos.add(snap())
        if (undos.size > 50) undos.removeAt(0)
        redos.clear()
    }

    private fun restore(from: ArrayList<Snap>, to: ArrayList<Snap>) {
        if (from.isEmpty()) return
        to.add(snap())
        val s = from.removeAt(from.lastIndex)
        loading = true
        setText(s.text)
        formats.clear()
        formats.addAll(s.formats)
        render()
        setSelection(s.cursor.coerceAtMost(length()))
        loading = false
        lastSnap = 0
        changed()
    }

    fun undo() = restore(undos, redos)
    fun redo() = restore(redos, undos)

    fun load(value: String, spans: String, defaultFont: Int) {
        loading = true
        setText(value)
        formats.clear()
        spans.split(';').filter { it.isNotEmpty() }.forEach {
            val (n, f) = it.split(':')
            repeat(n.toInt()) { formats.add(f.toInt()) }
        }
        while (formats.size < length()) formats.add(defaultFont)
        while (formats.size > length()) formats.removeAt(formats.lastIndex)
        render()
        undos.clear()
        redos.clear()
        loading = false
    }

    private fun runs(action: (Int, Int, Int) -> Unit) {
        var start = 0
        for (i in 1..formats.size) {
            if (i == formats.size || formats[i] != formats[start]) {
                action(start, i, formats[start])
                start = i
            }
        }
    }

    fun encode() = buildString { runs { a, b, f -> append("${b - a}:$f;") } }

    private fun render() {
        val e = editableText
        e.getSpans(0, e.length, Mine::class.java).forEach { e.removeSpan(it) }
        runs { a, b, f ->
            e.setSpan(Look(faces[f and FONT_MASK], f), a, b, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            val mark = (f and MARK_MASK) shr 6
            if (mark > 0) e.setSpan(Mark(MARKS[mark]), a, b, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    // Changes the selection if there is one, and the next typed text
    fun style(mask: Int, value: Int) {
        current = (current and mask.inv()) or value
        val a = minOf(selectionStart, selectionEnd)
        val b = maxOf(selectionStart, selectionEnd)
        if (a >= 0 && b > a) {
            remember()
            for (i in a until b) formats[i] = (formats[i] and mask.inv()) or value
            render()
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

    fun jumpTo(number: Int) = post {
        val match = words(text.toString()).getOrNull(number - 1) ?: return@post
        requestFocus()
        setSelection(match.range.first, match.range.last + 1)
    }
}

fun words(s: String) = Regex("[\\p{L}\\p{M}\\p{N}]+(['’\\-][\\p{L}\\p{M}\\p{N}]+)*").findAll(s).toList()

// Finds the linked word again, even if text before it was edited
fun locate(text: String, word: String, old: Int): Int {
    val all = words(text)
    return all.indices.filter { all[it].value == word }
        .minByOrNull { kotlin.math.abs(it + 1 - old) }?.plus(1) ?: 0
}
