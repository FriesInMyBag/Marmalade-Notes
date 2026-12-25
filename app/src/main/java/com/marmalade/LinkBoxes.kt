package com.marmalade

import android.graphics.*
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

private fun ordinal(n: Int) = "$n" + if (n % 100 in 11..13) "th" else when (n % 10) {
    1 -> "st"; 2 -> "nd"; 3 -> "rd"; else -> "th"
}

// Sharp and large in the middle, smoothly blurred toward the edges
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
    if (p.measureText(word) > w * 0.7f) p.textSize *= w * 0.7f / p.measureText(word)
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

@Composable
fun LinkCard(
    store: NoteStore, box: LinkBox, areaW: Int, areaH: Int,
    beforeFlip: () -> Unit, onOpen: (Int, Int) -> Unit, onDelete: () -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val w = with(density) { 240.dp.roundToPx() }
    val h = with(density) { 104.dp.roundToPx() }
    val maxX = (areaW - w).coerceAtLeast(0).toFloat()
    val maxY = (areaH - h).coerceAtLeast(0).toFloat()
    var x by remember(box.id) { mutableFloatStateOf(box.x * maxX) }
    var y by remember(box.id) { mutableFloatStateOf(box.y * maxY) }
    var flipped by remember(box.id) { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    val flipNow by rememberUpdatedState({ beforeFlip(); flipped = !flipped })
    val turn by animateFloatAsState(if (flipped) 180f else 0f, spring(0.7f, 200f), label = "turn")
    val tilt by animateFloatAsState(if (dragging) 18f else 7f, label = "tilt")

    val title = remember(box, flipped) { store.note(box.tnote).title.ifBlank { "Untitled" } }
    val pageNum = if (box.tpage == 0L) 1 else store.pageNum(box.tpage)
    val text = remember(box, flipped) { store.page(box.tnote, pageNum).text }
    val number = if (box.word.isEmpty()) 0 else locate(text, box.word, box.idx)

    val ink = MaterialTheme.colorScheme.onSurface.toArgb()
    val accent = MaterialTheme.colorScheme.primary.toArgb()
    val picture = remember(title, text, number, ink, h, areaH) {
        val all = words(text).map { it.value }
        val at = if (number > 0) number - 1 else 0
        fun part(from: Int, to: Int) =
            all.subList(from.coerceIn(0, all.size), to.coerceIn(0, all.size)).joinToString(" ")
        val face = loadFaces(context)[1]
        if (number > 0) lens(w, h, part(at - 8, at - 3), part(at - 3, at), box.word, part(at + 1, at + 4), part(at + 4, at + 9), face, ink, accent)
        else lens(w, h, if (box.tpage == 0L) "Whole note" else "Page $pageNum", "", title, "", part(0, 6), face, ink, accent)
    }.asImageBitmap()

    val shape = RoundedCornerShape(18.dp)
    Box(
        Modifier
            .offset { IntOffset(x.roundToInt(), y.roundToInt()) }
            .size(240.dp, 104.dp)
            .pointerInput(box.id) { detectTapGestures(onDoubleTap = { flipNow() }) }
            .pointerInput(box.id, maxX, maxY) {
                detectDragGestures(
                    onDragStart = { dragging = true },
                    onDragCancel = { dragging = false },
                    onDragEnd = {
                        dragging = false
                        store.moveBox(box.id, if (maxX > 0) x / maxX else 0f, if (maxY > 0) y / maxY else 0f)
                    }
                ) { change, d ->
                    change.consume()
                    x = (x + d.x).coerceIn(0f, maxX)
                    y = (y + d.y).coerceIn(0f, maxY)
                }
            }
            .graphicsLayer { rotationY = turn; rotationX = tilt; cameraDistance = 14 * density.density }
    ) {
        // Lower slab gives the box its thickness
        Box(Modifier.fillMaxSize().offset(y = 5.dp).shadow(10.dp, shape).background(MaterialTheme.colorScheme.primary, shape))
        Box(
            Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant, shape)
                .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f), shape),
            contentAlignment = Alignment.Center
        ) {
            if (turn <= 90f) Image(picture, "Linked text", Modifier.fillMaxSize())
            else Column(Modifier.fillMaxSize().graphicsLayer { rotationY = 180f }.padding(horizontal = 12.dp, vertical = 4.dp)) {
                Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                val where = if (box.tpage == 0L) "Whole note" else "Page $pageNum"
                val which = when {
                    box.word.isEmpty() -> ""
                    number == 0 -> " · word was removed"
                    else -> " · ${ordinal(number)} word"
                }
                Text(where + which, maxLines = 1, style = MaterialTheme.typography.labelSmall)
                Row {
                    TextButton(onClick = { onOpen(pageNum, number) }) { Text("Open") }
                    TextButton(onClick = onDelete) { Text("Remove") }
                }
            }
        }
    }
}

@Composable
fun LinkPicker(store: NoteStore, onDismiss: () -> Unit, onPick: (Long, Long, String, Int) -> Unit) {
    var note by remember { mutableStateOf<Note?>(null) }
    var page by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }

    @Composable
    fun Choice(label: String, action: () -> Unit) =
        Text(label, Modifier.fillMaxWidth().clickable(onClick = action).padding(12.dp))

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        title = { Text(if (note == null) "Link to note" else if (page == 0) "Choose page" else "Choose word") },
        text = {
            val n = note
            Column(Modifier.height(360.dp)) {
                if (n == null) LazyColumn {
                    items(store.list(false, "")) { item -> Choice(item.title.ifBlank { "Untitled" }) { note = item } }
                } else if (page == 0) LazyColumn {
                    item { Choice("Link the whole note") { onPick(n.id, 0, "", 0) } }
                    items((1..store.pageCount(n.id)).toList()) { Choice("Page $it") { page = it } }
                } else {
                    val data = remember(page) { store.page(n.id, page) }
                    val all = remember(page) { words(data.text).mapIndexed { i, m -> i + 1 to m.value } }
                    OutlinedTextField(query, { query = it }, placeholder = { Text("Find a word") }, singleLine = true)
                    LazyColumn {
                        item { Choice("Link this whole page") { onPick(n.id, data.uid, "", 0) } }
                        items(all.filter { it.second.contains(query, true) }) { (i, word) ->
                            Choice("$i.  $word") { onPick(n.id, data.uid, word, i) }
                        }
                    }
                }
            }
        }
    )
}
