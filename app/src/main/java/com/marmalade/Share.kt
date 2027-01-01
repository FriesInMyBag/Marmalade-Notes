package com.marmalade

import android.content.Context
import android.graphics.*
import android.graphics.drawable.BitmapDrawable
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.text.*
import android.util.Base64
import android.util.TypedValue
import android.view.View
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.random.Random

var imageDir: File? = null
private val cache = android.util.LruCache<Int, Bitmap>(8)

fun loadImage(id: Int): Bitmap? =
    cache.get(id) ?: BitmapFactory.decodeFile(File(imageDir, "$id.jpg").path)?.also { cache.put(id, it) }

fun imageSpanDrawable(id: Int): BitmapDrawable? {
    val bitmap = loadImage(id) ?: return null
    val res = android.content.res.Resources.getSystem()
    val max = res.displayMetrics.widthPixels - 96
    val scale = minOf(max.toFloat() / bitmap.width, max * 1.3f / bitmap.height)
    return BitmapDrawable(res, bitmap).apply {
        setBounds(0, 0, (bitmap.width * scale).toInt(), (bitmap.height * scale).toInt())
    }
}

private fun newImageId() = Random.nextInt(1, 0x3FFFFF)

private fun addImage(context: Context, uri: Uri): Int {
    val bytes = context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
    var sample = 1
    while (maxOf(o.outWidth, o.outHeight) / sample > 1600) sample *= 2
    val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })!!
    val turn = when (android.media.ExifInterface(bytes.inputStream()).getAttributeInt("Orientation", 1)) {
        3 -> 180f; 6 -> 90f; 8 -> 270f; else -> 0f
    }
    val turned = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, Matrix().apply { postRotate(turn) }, true)
    val flat = Bitmap.createBitmap(turned.width, turned.height, Bitmap.Config.ARGB_8888)
    Canvas(flat).apply { drawColor(Color.WHITE); drawBitmap(turned, 0f, 0f, null) }
    val id = newImageId()
    imageDir!!.mkdirs()
    File(imageDir, "$id.jpg").outputStream().use { flat.compress(Bitmap.CompressFormat.JPEG, 85, it) }
    return id
}

private fun imagesIn(spans: String) =
    spans.split(';').filter { it.isNotEmpty() }.map { imageOf(it.substringAfter(':').toInt()) }.filter { it > 0 }

private fun numbers(store: NoteStore, sql: String): List<Long> =
    store.readableDatabase.rawQuery(sql, null).use {
        buildList { while (it.moveToNext()) add(it.getLong(0)) }
    }

// Erases pictures and box settings that nothing uses anymore
fun cleanImages(context: Context, store: NoteStore) {
    val used = HashSet<Int>()
    store.readableDatabase.rawQuery("SELECT spans FROM pages", null).use {
        while (it.moveToNext()) used.addAll(imagesIn(it.getString(0)))
    }
    numbers(store, "SELECT idx FROM boxes WHERE tnote = 0").forEach { used.add(it.toInt()) }
    RichEditText.clipFormats.forEach { used.add(imageOf(it)) }
    File(context.filesDir, "images").listFiles()?.forEach {
        val id = it.nameWithoutExtension.toIntOrNull()
        if (id != null && id !in used) {
            it.writeBytes(ByteArray(it.length().toInt()))
            it.delete()
            cache.remove(id)
        }
    }
    val alive = numbers(store, "SELECT id FROM boxes").toHashSet()
    val prefs = context.getSharedPreferences("boxes", Context.MODE_PRIVATE)
    val edit = prefs.edit()
    prefs.all.keys.filter { it.drop(1).toLongOrNull() !in alive }.forEach { edit.remove(it) }
    edit.apply()
}

private fun toJson(context: Context, store: NoteStore, start: List<Long>, follow: Boolean): String {
    val prefs = context.getSharedPreferences("boxes", Context.MODE_PRIVATE)
    imageDir = File(context.filesDir, "images")
    val queue = start.toMutableList()
    val notes = JSONArray()
    val images = JSONObject()
    fun addPicture(id: Int) {
        val f = File(imageDir, "$id.jpg")
        if (f.exists()) images.put("$id", Base64.encodeToString(f.readBytes(), Base64.NO_WRAP))
    }
    val trashed = numbers(store, "SELECT id FROM notes WHERE trashed = 1").toHashSet()
    var i = 0
    while (i < queue.size) {
        val id = queue[i++]
        val n = store.note(id)
        val pages = JSONArray()
        for (num in 1..store.pageCount(id)) {
            val p = store.page(id, num)
            imagesIn(p.spans).forEach { addPicture(it) }
            val boxes = JSONArray()
            store.boxes(p.uid).forEach { b ->
                if (b.tnote == 0L) addPicture(b.idx)
                else if (b.tnote !in queue) {
                    if (follow && store.exists(b.tnote)) queue.add(b.tnote) else return@forEach
                }
                boxes.put(JSONObject().put("x", b.x.toDouble()).put("anchor", b.anchor).put("dy", b.dy.toDouble())
                    .put("tnote", b.tnote).put("tpage", b.tpage.toString()).put("word", b.word).put("idx", b.idx)
                    .put("w", prefs.getFloat("w${b.id}", if (b.tnote == 0L) 200f else 240f).toDouble())
                    .put("h", prefs.getFloat("h${b.id}", 104f).toDouble())
                    .put("collapsed", prefs.getBoolean("c${b.id}", false)))
            }
            pages.put(JSONObject().put("uid", p.uid.toString()).put("text", p.text).put("spans", p.spans).put("boxes", boxes))
        }
        notes.put(JSONObject().put("id", id).put("title", n.title).put("font", n.font)
            .put("color", n.color).put("folder", n.folder).put("pinned", n.pinned)
            .put("trashed", id in trashed).put("pages", pages))
    }
    return JSONObject().put("app", "marmalade").put("notes", notes).put("images", images).toString()
}

private fun fromJson(context: Context, store: NoteStore, json: String) {
    val root = JSONObject(json)
    require(root.getString("app") == "marmalade")
    val prefs = context.getSharedPreferences("boxes", Context.MODE_PRIVATE).edit()
    val notes = root.getJSONArray("notes")
    val images = root.getJSONObject("images")
    val imageMap = HashMap<Int, Int>()
    imageDir = File(context.filesDir, "images").apply { mkdirs() }
    images.keys().forEach {
        val id = newImageId()
        File(imageDir, "$id.jpg").writeBytes(Base64.decode(images.getString(it), Base64.NO_WRAP))
        imageMap[it.toInt()] = id
    }
    val noteMap = HashMap<Long, Long>()
    val pageMap = HashMap<String, Long>()
    val db = store.writableDatabase
    db.beginTransaction()
    try {
        for (i in 0 until notes.length()) {
            val n = notes.getJSONObject(i)
            val id = store.create()
            noteMap[n.getLong("id")] = id
            db.execSQL("UPDATE notes SET font = ? WHERE id = ?", arrayOf(n.getInt("font").coerceIn(0, 2), id))
            store.setFolder(id, n.getString("folder").take(30))
            store.setColor(id, n.getInt("color").coerceIn(0, NOTE_COLORS.lastIndex))
            store.pin(id, n.optBoolean("pinned"))
            store.trash(id, n.optBoolean("trashed"))
            val pages = n.getJSONArray("pages")
            for (j in 0 until minOf(pages.length(), MAX_PAGES)) {
                if (j > 0) store.addPage(id)
                val p = pages.getJSONObject(j)
                var total = 0
                val spans = p.getString("spans").split(';').filter { it.isNotEmpty() }.joinToString("") {
                    val (count, f) = it.split(':').map(String::toInt)
                    total += count
                    require(count in 1..MAX_CHARS && total <= MAX_CHARS && f and 3 < 3 && (f shr 6 and 7) < 5)
                    val high = if (f < 0) SIZED or (sizeOf(f).coerceIn(10, 48) shl 9)
                    else (imageMap[imageOf(f)] ?: 0) shl 9
                    "$count:${(f and 511) or high};"
                }
                store.save(id, n.getString("title").take(200), j + 1, p.getString("text").take(MAX_CHARS), spans)
                pageMap[p.getString("uid")] = store.page(id, j + 1).uid
            }
        }
        for (i in 0 until notes.length()) {
            val pages = notes.getJSONObject(i).getJSONArray("pages")
            val id = noteMap.getValue(notes.getJSONObject(i).getLong("id"))
            for (j in 0 until minOf(pages.length(), MAX_PAGES)) {
                val boxes = pages.getJSONObject(j).getJSONArray("boxes")
                val uid = store.page(id, j + 1).uid
                for (k in 0 until boxes.length()) {
                    val b = boxes.getJSONObject(k)
                    val isImage = b.getLong("tnote") == 0L
                    val target = if (isImage) 0L else noteMap[b.getLong("tnote")] ?: continue
                    val idx = if (isImage) imageMap[b.getInt("idx")] ?: continue else b.getInt("idx")
                    store.addBox(id, uid, target, pageMap[b.getString("tpage")] ?: 0L,
                        b.getString("word"), idx, b.getInt("anchor"))
                    val made = store.boxes(uid).maxByOrNull { it.id }!!
                    made.x = b.getDouble("x").toFloat().coerceIn(0f, 1f)
                    made.dy = b.getDouble("dy").toFloat()
                    store.moveBox(made)
                    prefs.putFloat("w${made.id}", b.getDouble("w").toFloat().coerceIn(if (isImage) 80f else 180f, 360f))
                    prefs.putFloat("h${made.id}", b.getDouble("h").toFloat().coerceIn(104f, 300f))
                    prefs.putBoolean("c${made.id}", b.optBoolean("collapsed"))
                }
            }
        }
        db.setTransactionSuccessful()
        prefs.apply()
        val marks = context.getSharedPreferences("imported", Context.MODE_PRIVATE).edit()
        noteMap.values.forEach { marks.putBoolean("$it", true) }
        marks.apply()
    } finally {
        db.endTransaction()
    }
}

private class PdfColors(val back: Int, val ink: Int, val card: Int, val accent: Int)
private class Placed(val box: LinkBox, val rect: RectF, val collapsed: Boolean, val photo: Bitmap?)

private val PENCIL = Color.rgb(0x3C, 0x3C, 0x42)
private val SHEET = Color.rgb(0xFB, 0xF8, 0xF0)

// A hand-drawn outline: a few light, slightly shaky passes
private fun sketch(canvas: Canvas, r: RectF, radius: Float, d: Float, seed: Int) {
    val random = Random(seed)
    val shape = Path().apply { addRoundRect(r, radius, radius, Path.Direction.CW) }
    val measure = PathMeasure(shape, true)
    val point = FloatArray(2)
    val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = PENCIL
    }
    listOf(210, 130, 85).forEach { strength ->
        val line = Path()
        var at = 0f
        while (at < measure.length) {
            measure.getPosTan(at, point, null)
            val x = point[0] + (random.nextFloat() - 0.5f) * 1.6f * d
            val y = point[1] + (random.nextFloat() - 0.5f) * 1.6f * d
            if (at == 0f) line.moveTo(x, y) else line.lineTo(x, y)
            at += 7 * d
        }
        line.close()
        pen.alpha = strength
        pen.strokeWidth = 0.9f * d
        canvas.drawPath(line, pen)
    }
}

// Clear in the middle, softer and lighter toward the border
private fun soften(canvas: Canvas, r: RectF, radius: Float, d: Float) {
    val veil = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2 * d
        color = SHEET
    }
    for (i in 0 until 10) {
        val inset = (i * 2 + 1) * d
        val left = 1f - i / 10f
        veil.alpha = (210 * left * left).toInt()
        val corner = (radius - inset).coerceAtLeast(2 * d)
        canvas.drawRoundRect(RectF(r).apply { inset(inset, inset) }, corner, corner, veil)
    }
}

// Redraws a copy of the photo with color pencil strokes; the original is not changed
private fun colorPencil(photo: Bitmap, wide: Float, tall: Float): Bitmap {
    val w = wide.toInt().coerceIn(2, 700)
    val h = (w * tall / wide).toInt().coerceIn(2, 1400)
    val source = IntArray(w * h)
    Bitmap.createScaledBitmap(photo, w, h, true).getPixels(source, 0, w, 0, 0, w, h)
    val out = IntArray(w * h)
    val random = Random(w * 31 + h)
    fun light(c: Int) = (Color.red(c) * 3 + Color.green(c) * 6 + Color.blue(c)) / 10
    for (y in 0 until h) for (x in 0 until w) {
        val i = y * w + x
        val c = source[i]
        val lum = light(c)
        val edge = kotlin.math.abs(lum - light(source[if (x < w - 1) i + 1 else i])) +
            kotlin.math.abs(lum - light(source[if (y < h - 1) i + w else i]))
        val stroke = (x + y + random.nextInt(3)) % 6 < 4
        val cover = (0.45f + 0.55f * (1f - lum / 255f)) * (if (stroke) 1f else 0.55f)
        val line = (edge / 90f).coerceAtMost(0.8f)
        fun mix(value: Int, paper: Int, lead: Int): Int {
            val rich = (lum + (value - lum) * 1.35f).coerceIn(0f, 255f)
            val colored = paper + (rich - paper) * cover
            return (colored + (lead - colored) * line).toInt().coerceIn(0, 255)
        }
        out[i] = Color.rgb(
            mix(Color.red(c), 0xFB, 0x3C),
            mix(Color.green(c), 0xF8, 0x3C),
            mix(Color.blue(c), 0xF0, 0x42)
        )
    }
    return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
}

// Draws each note page the way the editor shows it
private fun writePdf(context: Context, store: NoteStore, id: Long, uri: Uri, width: Int, c: PdfColors) {
    val faces = loadFaces(context)
    val note = store.note(id)
    val prefs = context.getSharedPreferences("boxes", Context.MODE_PRIVATE)
    val isTange = context.getSharedPreferences("ui", Context.MODE_PRIVATE)
        .all["tangeNote"]?.toString()?.toLongOrNull() == id
    val metrics = context.resources.displayMetrics
    val d = metrics.density
    fun sp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, metrics)
    val pad = 16 * d
    val count = store.pageCount(id)
    val pdf = PdfDocument()
    try {
        for (num in 1..count) {
            val p = store.page(id, num)
            val view = RichEditText(context)
            view.load(p.text, p.spans, note.font)
            view.hint = ""
            view.setTextColor(c.ink)
            view.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            view.layout(0, 0, width, view.measuredHeight)
            val titleInk = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = faces[1]; textSize = sp(24f); color = c.ink }
            val small = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = faces[2]; textSize = sp(11f); color = c.ink }
            val name = note.title.ifBlank { "Untitled" }
            val title = StaticLayout.Builder.obtain(name, 0, name.length, titleInk, (width - 2 * pad).toInt()).build()
            val header = pad + title.height + 32 * d
            val placed = store.boxes(p.uid).map { b ->
                val photo = if (b.tnote == 0L) loadImage(b.idx) else null
                val ratio = photo?.let { it.height.toFloat() / it.width } ?: 1f
                val (wide, tall) = boxSize(
                    b.tnote == 0L, prefs.getFloat("w${b.id}", if (b.tnote == 0L) 200f else 240f),
                    prefs.getFloat("h${b.id}", 104f), ratio, width / d
                )
                val collapsed = prefs.getBoolean("c${b.id}", false)
                val w = (if (collapsed) 52f else wide) * d
                val h = (if (collapsed) 36f else tall) * d
                val x = if (collapsed) (if (b.x < 0.5f) 0f else width - w)
                else b.x * (width - wide * d).coerceAtLeast(0f)
                val y = (view.lineY(b.anchor) + b.dy * d).coerceAtLeast(0f)
                Placed(b, RectF(x, y, x + w, y + h), collapsed, photo)
            }
            val bottom = maxOf(view.height.toFloat(), placed.maxOfOrNull { it.rect.bottom + 6 * d } ?: 0f)
            val total = maxOf(header + bottom + pad, width * 1.6f)
            val scale = minOf(595f / width, 14400f / total)
            val page = pdf.startPage(
                PdfDocument.PageInfo.Builder((width * scale).toInt(), (total * scale).toInt(), num).create()
            )
            val canvas = page.canvas
            canvas.drawColor(c.back)
            canvas.scale(scale, scale)
            canvas.save()
            canvas.translate(pad, pad)
            title.draw(canvas)
            canvas.restore()
            canvas.drawText("Page $num / $count · ${words(p.text).size} words", pad, header - 10 * d, small)
            canvas.translate(0f, header)
            view.draw(canvas)
            val brush = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.5f * d
                color = BoxGrey.toArgb()
            }
            val penciled = TextPaint(small).apply { color = PENCIL }
            placed.forEach {
                val r = it.rect
                val isImage = it.box.tnote == 0L
                val radius = (if (isImage) 12 else 18) * d
                // One outline underneath for the 3D look; Tange's boxes are flat paper
                if (!isTange && !it.collapsed) {
                    canvas.drawRoundRect(RectF(r).apply { offset(0f, 4 * d) }, radius, radius, outline)
                }
                brush.color = if (isTange) SHEET else c.card
                canvas.drawRoundRect(r, radius, radius, brush)
                canvas.save()
                canvas.clipPath(Path().apply { addRoundRect(r, radius, radius, Path.Direction.CW) })
                if (it.collapsed) {
                    canvas.drawText(
                        if (isImage) "Pic" else "Link", r.left + 12 * d, r.centerY() + 4 * d,
                        if (isTange) penciled else small
                    )
                } else if (isImage) {
                    it.photo?.let { photo ->
                        val shown = if (isTange) colorPencil(photo, r.width(), r.height()) else photo
                        canvas.drawBitmap(shown, null, r, brush)
                    }
                } else {
                    val image = linkPicture(
                        store, it.box, faces[1], r.width().toInt(), r.height().toInt(),
                        if (isTange) PENCIL else c.ink, c.accent
                    )
                    canvas.drawBitmap(image, null, r, brush)
                    if (isTange) soften(canvas, r, radius, d)
                }
                canvas.restore()
                if (isTange) sketch(canvas, r, radius, d, it.box.id.hashCode())
                else canvas.drawRoundRect(r, radius, radius, outline)
            }
            pdf.finishPage(page)
        }
        context.contentResolver.openOutputStream(uri)!!.use { pdf.writeTo(it) }
    } finally {
        pdf.close()
    }
}

private fun attempt(context: Context, ok: String, action: () -> Unit) {
    val message = runCatching(action).fold({ ok }, { "Something went wrong with that file" })
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}

@Composable
fun rememberShare(
    store: NoteStore, id: Long, save: () -> Unit, width: () -> Int, onImage: (Int) -> Unit
): (String) -> Unit {
    val context = LocalContext.current
    var linked by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    val colors = PdfColors(
        scheme.background.toArgb(), scheme.onSurface.toArgb(),
        scheme.surfaceVariant.toArgb(), scheme.primary.toArgb()
    )
    val image = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) attempt(context, "Image added") { onImage(addImage(context, uri)) }
    }
    val json = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) attempt(context, "Saved") {
            save()
            val data = toJson(context, store, listOf(id), linked)
            context.contentResolver.openOutputStream(uri)!!.use { it.write(data.toByteArray()) }
        }
    }
    val pdf = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) attempt(context, "PDF saved") { save(); writePdf(context, store, id, uri, width(), colors) }
    }
    val name = store.note(id).title.ifBlank { "note" }
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text("Include linked notes?") },
        text = { Text("Including them makes boxes work, but the other person can read those whole notes.") },
        confirmButton = { TextButton({ asking = false; linked = true; json.launch("$name.json") }) { Text("Include") } },
        dismissButton = { TextButton({ asking = false; linked = false; json.launch("$name.json") }) { Text("Only this note") } }
    )
    return { action ->
        when (action) {
            "image" -> image.launch("image/*")
            "json" -> asking = true
            else -> pdf.launch("$name.pdf")
        }
    }
}

@Composable
fun BackupButton(store: NoteStore, colors: ButtonColors) {
    val context = LocalContext.current
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) attempt(context, "Backup saved") {
            val data = toJson(context, store, numbers(store, "SELECT id FROM notes ORDER BY updated"), false)
            context.contentResolver.openOutputStream(uri)!!.use { it.write(data.toByteArray()) }
        }
    }
    TextButton({ save.launch("marmalade-backup.json") }, colors = colors) { Text("Back up all") }
}

@Composable
fun ImportButton(store: NoteStore, colors: ButtonColors, version: Int, onDone: () -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(version) { cleanImages(context, store) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) attempt(context, "Imported") {
            fromJson(context, store, context.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() })
            onDone()
        }
    }
    TextButton({ picker.launch(arrayOf("*/*")) }, colors = colors) { Text("Import") }
}
