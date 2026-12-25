package com.marmalade

import android.content.Context
import android.graphics.*
import android.text.SpannableStringBuilder
import android.widget.TextView
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.roundToInt

private fun ordinal(n: Int) = "$n" + if (n % 100 in 11..13) "th" else when (n % 10) {
    1 -> "st"; 2 -> "nd"; 3 -> "rd"; else -> "th"
}

// Sharp in the middle, smoothly blurred toward the edges
private fun lens(
    w: Int, h: Int, above: String, left: String, word: String, right: String, below: String,
    face: Typeface, ink: Int, accent: Int
): Bitmap {
    val sharp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = Canvas(sharp)
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = face; color = ink; textAlign = Paint.Align.CENTER; textSize = h * 0.14f
    }
    c.drawText(above, w / 2f, h * 0.23f, p)
    c.drawText(below, w / 2f, h * 0.87f, p)
    p.textSize = h * 0.25f
    p.color = accent
    p.isFakeBoldText = true
    if (p.measureText(word) > w * 0.8f) p.textSize *= w * 0.8f / p.measureText(word)
    val half = p.measureText(word) / 2
    c.drawText(word, w / 2f, h * 0.59f, p)
    p.color = ink
    p.isFakeBoldText = false
    p.textSize = h * 0.18f
    p.textAlign = Paint.Align.RIGHT
    c.drawText(left, w / 2f - half - h * 0.08f, h * 0.58f, p)
    p.textAlign = Paint.Align.LEFT
    c.drawText(right, w / 2f + half + h * 0.08f, h * 0.58f, p)

    var small = Bitmap.createScaledBitmap(sharp, w / 2, h / 2, true)
    small = Bitmap.createScaledBitmap(small, w / 4, h / 4, true)
    small = Bitmap.createScaledBitmap(small, w / 7, h / 7, true)
    val blur = Bitmap.createScaledBitmap(small, w, h, true).copy(Bitmap.Config.ARGB_8888, true)

    val gradient = RadialGradient(
        0f, 0f, 1f, intArrayOf(-0x1000000, -0x1000000, 0), floatArrayOf(0f, 0.4f, 1f), Shader.TileMode.CLAMP
    )
    gradient.setLocalMatrix(Matrix().apply { setScale(w * 0.5f, h * 0.8f); postTranslate(w / 2f, h / 2f) })
    val mask = Paint().apply { shader = gradient }
    mask.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), mask)
    mask.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
    Canvas(blur).drawRect(0f, 0f, w.toFloat(), h.toFloat(), mask)
    Canvas(blur).drawBitmap(sharp, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) })
    return blur
}

private class Info(val title: String, val page: Int, val text: String, val number: Int)

@Composable
fun LinkCard(
    store: NoteStore, box: LinkBox, edit: RichEditText, tick: () -> Int, areaW: Int,
    beforeFlip: () -> Unit, onOpen: (Int, Int) -> Unit, onDelete: () -> Unit
) {
    val density = LocalDensity.current
    val w = with(density) { 240.dp.roundToPx() }
    val h = with(density) { 104.dp.roundToPx() }
    val maxX = (areaW - w).coerceAtLeast(0).toFloat()
    var dragX by remember { mutableFloatStateOf(0f) }
    var dragY by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    var flipped by remember { mutableStateOf(false) }
    val flipNow by rememberUpdatedState({ beforeFlip(); flipped = !flipped })
    val turn by animateFloatAsState(if (flipped) 180f else 0f, spring(0.7f, 200f), label = "turn")
    val tilt by animateFloatAsState(if (dragging) 18f else 7f, label = "tilt")

    fun restingY() = edit.lineY(box.anchor) + box.dy * density.density

    val info = remember(box.id, flipped) {
        val page = if (box.tpage == 0L) 1 else store.pageNum(box.tpage)
        val text = store.page(box.tnote, page).text
        val number = if (box.word.isEmpty()) 0 else locate(text, box.word, box.idx)
        Info(store.note(box.tnote).title.ifBlank { "Untitled" }, page, text, number)
    }
    val length = words(box.word).size
    val ink = MaterialTheme.colorScheme.onSurface.toArgb()
    val accent = MaterialTheme.colorScheme.primary.toArgb()
    val picture = remember(info, ink) {
        val all = words(info.text).map { it.value }
        val at = info.number - 1
        fun part(from: Int, to: Int) =
            all.subList(from.coerceIn(0, all.size), to.coerceIn(0, all.size)).joinToString(" ")
        val face = edit.faces[1]
        if (info.number > 0) lens(
            w, h, part(at - 8, at - 3), part(at - 3, at), box.word,
            part(at + length, at + length + 3), part(at + length + 3, at + length + 8), face, ink, accent
        ) else lens(
            w, h, if (box.tpage == 0L) "Whole note" else "Page ${info.page}",
            "", info.title, "", part(0, 6), face, ink, accent
        )
    }.asImageBitmap()

    val shape = RoundedCornerShape(18.dp)
    Box(
        Modifier
            .offset {
                tick() // moves with scrolling without rebuilding the box
                if (dragging) IntOffset(dragX.roundToInt(), dragY.roundToInt())
                else IntOffset((box.x * maxX).roundToInt(), restingY().roundToInt())
            }
            .size(240.dp, 104.dp)
            .pointerInput(box.id) { detectTapGestures(onDoubleTap = { flipNow() }) }
            .pointerInput(box.id, maxX) {
                detectDragGestures(
                    onDragStart = { dragX = box.x * maxX; dragY = restingY(); dragging = true },
                    onDragCancel = { dragging = false },
                    onDragEnd = {
                        box.x = if (maxX > 0) dragX / maxX else 0f
                        box.anchor = edit.anchorAt(dragY.roundToInt())
                        box.dy = (dragY - edit.lineY(box.anchor)) / density.density
                        store.moveBox(box)
                        dragging = false
                    }
                ) { change, d ->
                    change.consume()
                    dragX = (dragX + d.x).coerceIn(0f, maxX)
                    dragY = (dragY + d.y).coerceIn(0f, (edit.height - h).coerceAtLeast(0).toFloat())
                }
            }
            .graphicsLayer { rotationY = turn; rotationX = tilt; cameraDistance = 14 * density.density }
    ) {
        Box(Modifier.fillMaxSize().offset(y = 5.dp).shadow(10.dp, shape).background(MaterialTheme.colorScheme.primary, shape))
        Box(
            Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant, shape)
                .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f), shape),
            contentAlignment = Alignment.Center
        ) {
            if (turn <= 90f) Image(picture, "Linked text", Modifier.fillMaxSize())
            else Column(Modifier.fillMaxSize().graphicsLayer { rotationY = 180f }.padding(horizontal = 12.dp, vertical = 4.dp)) {
                Text(info.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                val where = if (box.tpage == 0L) "Whole note" else "Page ${info.page}"
                val which = when {
@Composable
fun LinkCard(
    store: NoteStore, box: LinkBox, edit: RichEditText, tick: () -> Int, areaW: Int,
    beforeFlip: () -> Unit, onOpen: (Int, Int) -> Unit, onDelete: () -> Unit
) {
    val density = LocalDensity.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember { context.getSharedPreferences("boxes", Context.MODE_PRIVATE) }
    var bw by remember { mutableFloatStateOf(prefs.getFloat("w${box.id}", 240f)) }
    var bh by remember { mutableFloatStateOf(prefs.getFloat("h${box.id}", 104f)) }
    val widest = (areaW / density.density).coerceIn(180f, 360f)
    val w = with(density) { minOf(bw, widest).dp.roundToPx() }
    val h = with(density) { bh.dp.roundToPx() }
    val maxX = (areaW - w).coerceAtLeast(0).toFloat()
    var dragX by remember { mutableFloatStateOf(0f) }
    var dragY by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    var flipped by remember { mutableStateOf(false) }
    val flipNow by rememberUpdatedState({ beforeFlip(); flipped = !flipped })
    val turn by animateFloatAsState(if (flipped) 180f else 0f, spring(0.7f, 200f), label = "turn")
    val tilt by animateFloatAsState(if (dragging) 18f else 7f, label = "tilt")

    fun restingY() = edit.lineY(box.anchor) + box.dy * density.density

    val info = remember(box.id, flipped) {
        val page = if (box.tpage == 0L) 1 else store.pageNum(box.tpage)
        val text = store.page(box.tnote, page).text
        val number = if (box.word.isEmpty()) 0 else locate(text, box.word, box.idx)
        Info(store.note(box.tnote).title.ifBlank { "Untitled" }, page, text, number)
    }
    val length = words(box.word).size
    val ink = MaterialTheme.colorScheme.onSurface.toArgb()
    val accent = MaterialTheme.colorScheme.primary.toArgb()
    val shape = RoundedCornerShape(18.dp)

    Box(
        Modifier
            .offset {
                tick()
                if (dragging) IntOffset(dragX.roundToInt(), dragY.roundToInt())
                else IntOffset((box.x * maxX).roundToInt(), restingY().roundToInt())
            }
            .size(minOf(bw, widest).dp, bh.dp)
            .pointerInput(box.id) { detectTapGestures(onDoubleTap = { flipNow() }) }
            .pointerInput(box.id, maxX, h) {
                detectDragGestures(
                    onDragStart = { dragX = box.x * maxX; dragY = restingY(); dragging = true },
                    onDragCancel = { dragging = false },
                    onDragEnd = {
                        box.x = if (maxX > 0) dragX / maxX else 0f
                        box.anchor = edit.anchorAt(dragY.roundToInt())
                        box.dy = (dragY - edit.lineY(box.anchor)) / density.density
                        store.moveBox(box)
                        dragging = false
                    }
                ) { change, d ->
                    change.consume()
                    dragX = (dragX + d.x).coerceIn(0f, maxX)
                    dragY = (dragY + d.y).coerceIn(0f, (edit.height - h).coerceAtLeast(0).toFloat())
                }
            }
            .graphicsLayer { rotationY = turn; rotationX = tilt; cameraDistance = 14 * density.density }
    ) {
        Box(Modifier.fillMaxSize().offset(y = 5.dp).shadow(10.dp, shape).background(MaterialTheme.colorScheme.primary, shape))
        Box(
            Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant, shape)
                .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f), shape),
            contentAlignment = Alignment.Center
        ) {
            if (turn <= 90f) {
                val picture = remember(info, ink, w, h) {
                    val all = words(info.text).map { it.value }
                    val at = info.number - 1
                    fun part(from: Int, to: Int) =
                        all.subList(from.coerceIn(0, all.size), to.coerceIn(0, all.size)).joinToString(" ")
                    val face = edit.faces[1]
                    if (info.number > 0) lens(
                        w, h, part(at - 8, at - 3), part(at - 3, at), box.word,
                        part(at + length, at + length + 3), part(at + length + 3, at + length + 8), face, ink, accent
                    ) else lens(
                        w, h, if (box.tpage == 0L) "Whole note" else "Page ${info.page}",
                        "", info.title, "", part(0, 6), face, ink, accent
                    )
                }.asImageBitmap()
                Image(picture, "Linked text", Modifier.fillMaxSize())
            } else Box(Modifier.fillMaxSize().graphicsLayer { rotationY = 180f }) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                    Text(info.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                    val where = if (box.tpage == 0L) "Whole note" else "Page ${info.page}"
                    val which = when {
                        box.word.isEmpty() -> ""
                        info.number == 0 -> " · words were removed"
                        length == 1 -> " · ${ordinal(info.number)} word"
                        else -> " · ${ordinal(info.number)} to ${ordinal(info.number + length - 1)} word"
                    }
                    Text(where + which, maxLines = 1, style = MaterialTheme.typography.labelSmall)
                    Row {
                        TextButton(onClick = {
                            onOpen(info.page, if (info.number > 0) info.number * 10 + length else 0)
                        }) { Text("Open") }
                        TextButton(onClick = onDelete) { Text("Remove") }
                    }
                }
                Text(
                    "⤡",
                    Modifier.align(Alignment.BottomEnd).size(36.dp).pointerInput(box.id) {
                        detectDragGestures(onDragEnd = {
                            prefs.edit().putFloat("w${box.id}", bw).putFloat("h${box.id}", bh).apply()
                        }) { change, d ->
                            change.consume()
                            bw = (bw + d.x / density.density).coerceIn(180f, 360f)
                            bh = (bh + d.y / density.density).coerceIn(104f, 300f)
                        }
                    },
                    style = MaterialTheme.typography.titleLarge
                )
            }
        }
    }
}

private class PageView(context: Context) : TextView(context) {
    var picked: ((Int, Int) -> Unit)? = null
    override fun onSelectionChanged(start: Int, end: Int) {
        super.onSelectionChanged(start, end)
        if (end > start) picked?.invoke(start, end)
    }
}

private class Choice(val uid: Long, val phrase: String, val index: Int)

@Composable
fun LinkPicker(
    store: NoteStore, faces: List<Typeface>,
    onDismiss: () -> Unit, onPick: (Long, Long, String, Int) -> Unit
) {
    var note by remember { mutableStateOf<Note?>(null) }
    var choice by remember { mutableStateOf<Choice?>(null) }
    val notes = remember { store.list(false, "") }
    val ink = MaterialTheme.colorScheme.onSurface.toArgb()

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.statusBarsPadding().navigationBarsPadding().padding(12.dp)) {
                val n = note
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { if (n == null) onDismiss() else { note = null; choice = null } }) {
                        Text(if (n == null) "Cancel" else "Back")
                    }
                    Text(
                        n?.title?.ifBlank { "Untitled" } ?: "Choose a note",
                        maxLines = 1, style = MaterialTheme.typography.titleLarge
                    )
                }
                if (n == null) LazyColumn {
                    items(notes) { item ->
                        Text(
                            item.title.ifBlank { "Untitled" },
                            Modifier.fillMaxWidth().clickable { note = item }.padding(16.dp)
                        )
                    }
                } else {
                    Text("Long-press a word to select it", style = MaterialTheme.typography.labelSmall)
                    val count = remember(n.id) { store.pageCount(n.id) }
                    LazyColumn(Modifier.weight(1f)) {
                        items(count, key = { it }) { i ->
                            val page = remember(n.id) { store.page(n.id, i + 1) }
                            if (count > 1) Text("Page ${i + 1}", Modifier.padding(top = 16.dp), style = MaterialTheme.typography.labelSmall)
                            AndroidView(
                                modifier = Modifier.fillMaxWidth(),
                                factory = { context ->
                                    PageView(context).apply {
                                        textSize = 17f
                                        typeface = faces[0]
                                        setTextColor(ink)
                                        setTextIsSelectable(true)
                                        val styled = SpannableStringBuilder(page.text)
                                        paint(styled, decode(page.spans, page.text.length, n.font), faces, 0, styled.length)
                                        setText(styled, TextView.BufferType.SPANNABLE)
                                        picked = { start, end ->
                                            val all = words(page.text)
                                            val hit = all.filter { it.range.last >= start && it.range.first < end }.take(8)
                                            if (hit.isNotEmpty()) choice = Choice(
                                                page.uid, hit.joinToString(" ") { it.value },
                                                all.indexOfFirst { it.range.first == hit[0].range.first } + 1
                                            )
                                        }
                                    }
                                }
                            )
                        }
                    }
                    choice?.let { c ->
                        Button(onClick = { onPick(n.id, c.uid, c.phrase, c.index) }, Modifier.fillMaxWidth()) {
                            Text("Link “${c.phrase}”", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    TextButton(onClick = { onPick(n.id, 0, "", 0) }, Modifier.fillMaxWidth()) {
                        Text("Link whole note")
                    }
                }
            }
        }
    }
}
