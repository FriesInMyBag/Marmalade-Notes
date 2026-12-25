package com.marmalade

import android.content.Context
import android.graphics.*
import android.graphics.drawable.BitmapDrawable
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.text.*
import android.util.Base64
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.random.Random

var imageDir: File? = null
private var imageWidth = 0 // 0 = screen width
private val cache = android.util.LruCache<Int, Bitmap>(8)

fun imageSpanDrawable(id: Int): BitmapDrawable? {
    val bitmap = cache.get(id) ?: BitmapFactory.decodeFile(File(imageDir, "$id.jpg").path)
        ?.also { cache.put(id, it) } ?: return null
    val res = android.content.res.Resources.getSystem()
    val max = if (imageWidth > 0) imageWidth else res.displayMetrics.widthPixels - 96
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
    spans.split(';').filter { it.isNotEmpty() }.map { it.substringAfter(':').toInt() shr 9 }.filter { it > 0 }

// Erases images that no page uses anymore
fun cleanImages(context: Context, store: NoteStore) {
    val used = HashSet<Int>()
    store.readableDatabase.rawQuery("SELECT spans FROM pages", null).use {
        while (it.moveToNext()) used.addAll(imagesIn(it.getString(0)))
    }
    File(context.filesDir, "images").listFiles()?.forEach {
        val id = it.nameWithoutExtension.toIntOrNull()
        if (id != null && id !in used) {
            it.writeBytes(ByteArray(it.length().toInt()))
            it.delete()
            cache.remove(id)
        }
    }
}

private fun toJson(context: Context, store: NoteStore, root: Long, linked: Boolean): String {
    val prefs = context.getSharedPreferences("boxes", Context.MODE_PRIVATE)
    val queue = mutableListOf(root)
    val notes = JSONArray()
    val images = JSONObject()
    var i = 0
    while (i < queue.size) {
        val id = queue[i++]
        val n = store.note(id)
        val pages = JSONArray()
        for (num in 1..store.pageCount(id)) {
            val p = store.page(id, num)
            imagesIn(p.spans).forEach {
                val f = File(imageDir, "$it.jpg")
                if (f.exists()) images.put("$it", Base64.encodeToString(f.readBytes(), Base64.NO_WRAP))
            }
            val boxes = JSONArray()
            store.boxes(p.uid).forEach { b ->
                if (b.tnote == root || (linked && store.exists(b.tnote))) {
                    if (b.tnote !in queue) queue.add(b.tnote)
                    boxes.put(JSONObject().put("x", b.x.toDouble()).put("anchor", b.anchor).put("dy", b.dy.toDouble())
                        .put("tnote", b.tnote).put("tpage", b.tpage.toString()).put("word", b.word).put("idx", b.idx)
                        .put("w", prefs.getFloat("w${b.id}", 240f).toDouble())
                        .put("h", prefs.getFloat("h${b.id}", 104f).toDouble()))
                }
            }
            pages.put(JSONObject().put("uid", p.uid.toString()).put("text", p.text).put("spans", p.spans).put("boxes", boxes))
        }
        notes.put(JSONObject().put("id", id).put("title", n.title).put("font", n.font)
            .put("color", n.color).put("folder", n.folder).put("pages", pages))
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
            val pages = n.getJSONArray("pages")
            for (j in 0 until minOf(pages.length(), MAX_PAGES)) {
                if (j > 0) store.addPage(id)
                val p = pages.getJSONObject(j)
                var total = 0
                val spans = p.getString("spans").split(';').filter { it.isNotEmpty() }.joinToString("") {
                    val (count, f) = it.split(':').map(String::toInt)
                    total += count
                    require(count in 1..MAX_CHARS && total <= MAX_CHARS && f >= 0 && f and 3 < 3 && (f shr 6 and 7) < 5)
                    "$count:${(f and 511) or ((imageMap[f shr 9] ?: 0) shl 9)};"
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
                    val target = noteMap[b.getLong("tnote")] ?: continue
                    store.addBox(id, uid, target, pageMap[b.getString("tpage")] ?: 0L,
                        b.getString("word"), b.getInt("idx"), b.getInt("anchor"))
                    val made = store.boxes(uid).maxByOrNull { it.id }!!
                    made.x = b.getDouble("x").toFloat().coerceIn(0f, 1f)
                    made.dy = b.getDouble("dy").toFloat()
                    store.moveBox(made)
                    prefs.putFloat("w${made.id}", b.getDouble("w").toFloat().coerceIn(180f, 360f))
                    prefs.putFloat("h${made.id}", b.getDouble("h").toFloat().coerceIn(104f, 300f))
                }
            }
        }
        db.setTransactionSuccessful()
        prefs.apply()
    } finally {
        db.endTransaction()
    }
}

private fun writePdf(context: Context, store: NoteStore, id: Long, uri: Uri) {
    val faces = loadFaces(context)
    val note = store.note(id)
    val pdf = PdfDocument()
    var number = 0
    imageWidth = 515
    try {
        for (num in 1..store.pageCount(id)) {
            val p = store.page(id, num)
            val text = SpannableStringBuilder(p.text)
            paint(text, decode(p.spans, p.text.length, note.font), faces, 0, text.length)
            if (num == 1) text.insert(0, "${note.title.ifBlank { "Untitled" }}\n\n")
            store.boxes(p.uid).forEach {
                val where = if (it.tpage == 0L) "" else ", page ${store.pageNum(it.tpage)}"
                text.append("\n→ ${store.note(it.tnote).title.ifBlank { "Untitled" }}$where ${it.word}")
            }
            val ink = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 12f; typeface = faces[0]; color = Color.BLACK }
            val layout = StaticLayout.Builder.obtain(text, 0, text.length, ink, 515).build()
            var line = 0
            while (line < layout.lineCount) {
                val top = layout.getLineTop(line)
                var end = line + 1
                while (end < layout.lineCount && layout.getLineBottom(end) - top <= 762) end++
                val page = pdf.startPage(PdfDocument.PageInfo.Builder(595, 842, ++number).create())
                page.canvas.translate(40f, 40f - top)
                page.canvas.clipRect(0, top, 515, layout.getLineBottom(end - 1))
                layout.draw(page.canvas)
                pdf.finishPage(page)
                line = end
            }
        }
        context.contentResolver.openOutputStream(uri)!!.use { pdf.writeTo(it) }
    } finally {
        imageWidth = 0
        pdf.close()
    }
}

private fun attempt(context: Context, ok: String, action: () -> Unit) {
    val message = runCatching(action).fold({ ok }, { "Something went wrong with that file" })
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}

@Composable
fun rememberShare(store: NoteStore, id: Long, save: () -> Unit, onImage: (Int) -> Unit): (String) -> Unit {
    val context = LocalContext.current
    var linked by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }
    val image = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) attempt(context, "Image added") { onImage(addImage(context, uri)) }
    }
    val json = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) attempt(context, "Saved") {
            save()
            val data = toJson(context, store, id, linked)
            context.contentResolver.openOutputStream(uri)!!.use { it.write(data.toByteArray()) }
        }
    }
    val pdf = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) attempt(context, "PDF saved") { save(); writePdf(context, store, id, uri) }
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
