@file:OptIn(ExperimentalMaterial3Api::class)

package com.marmalade

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import java.text.DateFormat
import java.util.Date

// Swipe or tap to hide and show a bar
@Composable
private fun Handle(hideDirection: Float, set: (Boolean) -> Unit, toggle: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(22.dp)
            .pointerInput(Unit) {
                var total = 0f
                detectVerticalDragGestures(
                    onDragStart = { total = 0f },
                    onDragEnd = {
                        if (total * hideDirection > 20) set(true)
                        else if (total * hideDirection < -20) set(false)
                    }
                ) { change, d -> change.consume(); total += d }
            }
            .clickable(onClickLabel = "Show or hide bar") { toggle() },
        contentAlignment = Alignment.Center
    ) {
        Box(Modifier.size(48.dp, 5.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(50)))
    }
}

@Composable
fun Editor(
    store: NoteStore, target: Target,
    onFollow: (Int, Target) -> Unit, onClose: () -> Unit
) {
    val id = target.note
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("ui", Context.MODE_PRIVATE) }
    val start = remember { store.note(id) }
    var page by remember { mutableIntStateOf(target.page.coerceIn(1, store.pageCount(id))) }
    var count by remember { mutableIntStateOf(store.pageCount(id)) }
    var title by remember { mutableStateOf(start.title) }
    var pinned by remember { mutableStateOf(start.pinned) }
    var folder by remember { mutableStateOf(start.folder) }
    var color by remember { mutableIntStateOf(start.color) }
    var length by remember { mutableIntStateOf(0) }
    var total by remember { mutableIntStateOf(0) }
    var fmt by remember { mutableIntStateOf(start.font) }
    var uid by remember { mutableLongStateOf(0L) }
    var boxes by remember { mutableStateOf(emptyList<LinkBox>()) }
    var tick by remember { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf("") }
    var picking by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    var dirty by remember { mutableStateOf(false) }
    var hideTop by remember { mutableStateOf(prefs.getBoolean("hideTop", false)) }
    var hideBottom by remember { mutableStateOf(prefs.getBoolean("hideBottom", false)) }
    val edit = remember { RichEditText(context).apply { current = start.font } }

    fun setTop(v: Boolean) { hideTop = v; prefs.edit().putBoolean("hideTop", v).apply() }
    fun setBottom(v: Boolean) { hideBottom = v; prefs.edit().putBoolean("hideBottom", v).apply() }
    fun measure() {
        length = edit.length()
        total = words(edit.text.toString()).size
    }
    fun show() {
        val p = store.page(id, page)
        edit.load(p.text, p.spans, start.font)
        uid = p.uid
        boxes = store.boxes(uid)
        measure()
    }
    fun save() {
        if (dirty) {
            store.save(id, title, page, edit.text.toString(), edit.encode())
            boxes.forEach { store.moveBox(it) }
            dirty = false
        }
    }
    val saver = remember { Runnable { save(); measure() } }
    fun later() {
        dirty = true
        edit.removeCallbacks(saver)
        edit.postDelayed(saver, 800)
    }
    fun go(n: Int) { save(); page = n; show() }
    fun close() {
        save()
        if (title.isBlank() && count == 1 && edit.length() == 0 && store.boxCount(id) == 0) store.deleteForever(id)
        onClose()
    }
    fun act(action: () -> Unit) { action(); fmt = edit.current }
    val share = rememberShare(store, id, { save() }, { edit.insertImage(it) }) 

    remember {
        edit.changed = { later(); tick++ }
        edit.moved = { tick++ }
        edit.edited = { at, removed, added ->
            boxes.forEach {
                if (it.anchor >= at + removed) it.anchor += added - removed
                else if (it.anchor > at) it.anchor = at
            }
        }
        show()
    }
    LaunchedEffect(Unit) { if (target.word > 0) edit.jumpTo(target.word) }
    DisposableEffect(Unit) { onDispose { edit.removeCallbacks(saver) } }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { save() }
    BackHandler { close() }

    val ink = MaterialTheme.colorScheme.onSurface.toArgb()

    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.statusBarsPadding().navigationBarsPadding().imePadding()) {
            if (!hideTop) {
                TopAppBar(
                    title = {},
                    navigationIcon = {
                        IconButton(onClick = { close() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                    },
                    actions = {
                        TextButton(onClick = { edit.undo() }) { Text("Undo") }
                        TextButton(onClick = { edit.redo() }) { Text("Redo") }
                        IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Menu") }
                        DropdownMenu(menu, { menu = false }) {
                            @Composable
                            fun item(label: String, action: () -> Unit) =
                                DropdownMenuItem({ Text(label) }, { menu = false; action() })
                            item(if (pinned) "Unpin" else "Pin") { pinned = !pinned; store.pin(id, pinned) }
                            item("Folder") { naming = true }
                            item("Change color") { color = (color + 1) % NOTE_COLORS.size; store.setColor(id, color) }
                            item("Add image") { share("image") }
                            item("Export Marmalade file") { share("json") }
                            item("Export PDF") { share("pdf") }                            
                            item("Share as text") {
                                save()
                                val all = (1..count).joinToString("\n\n") { store.page(id, it).text }
                                val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                                    .putExtra(Intent.EXTRA_TEXT, "$title\n\n$all".take(100_000))
                                context.startActivity(Intent.createChooser(send, "Share note"))
                            }
                            item("Move to trash") { save(); store.trash(id, true); onClose() }
                            if (count > 1) item("Delete this page forever") { confirm = "page" }
                            item("Delete note forever") { confirm = "note" }
                        }
                    }
                )
                TextField(
                    title, { title = it.take(200); later() }, Modifier.fillMaxWidth(),
                    placeholder = { Text("Title") },
                    textStyle = MaterialTheme.typography.headlineSmall,
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent
                    )
                )
                Text(
                    "$total words · $length / $MAX_CHARS",
                    Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.labelSmall
                )
            }
            Handle(-1f, { setTop(it) }) { setTop(!hideTop) }

            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).clipToBounds()) {
                val w = constraints.maxWidth
                AndroidView(
                    factory = { edit },
                    modifier = Modifier.fillMaxSize(),
                    update = { it.setTextColor(ink); it.setHintTextColor((ink and 0x00FFFFFF) or 0x66000000) }
                )
                boxes.forEach { box ->
                    key(box.id) {
                        LinkCard(
                            store, box, edit, { tick }, w,
                            beforeFlip = { save() },
                            onOpen = { n, word ->
                                save()
                                if (box.tnote == id) {
                                    go(n)
                                    if (word > 0) edit.jumpTo(word)
                                } else onFollow(page, Target(box.tnote, n, word))
                            },
                            onDelete = { save(); store.deleteBox(box.id); boxes = store.boxes(uid) }
                        )
                    }
                }
            }

            Handle(1f, { setBottom(it) }) { setBottom(!hideBottom) }
            if (!hideBottom) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                    Arrangement.spacedBy(6.dp), Alignment.CenterVertically
                ) {
                    AssistChip({ save(); picking = true }, { Text("＋ Box") })
                    SLOT_NAMES.forEachIndexed { i, name ->
                        FilterChip(fmt and FONT_MASK == i, { act { edit.style(FONT_MASK, i) } }, { Text(name) })
                    }
                    listOf("B" to BOLD, "I" to ITALIC, "U" to UNDER, "S" to STRIKE).forEach { (name, bit) ->
                        FilterChip(fmt and bit != 0, { act { edit.toggle(bit) } }, { Text(name) })
                    }
                    listOf("No mark", "Yellow", "Orange", "Green", "Pink").forEachIndexed { i, name ->
                        FilterChip(
                            (fmt and MARK_MASK) shr 6 == i, { act { edit.style(MARK_MASK, i shl 6) } }, { Text(name) },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = if (i == 0) Color.Transparent else Color(MARKS[i])
                            )
                        )
                    }
                    AssistChip({ edit.check() }, { Text("☑ List") })
                    AssistChip({ edit.insert(DateFormat.getDateTimeInstance().format(Date())) }, { Text("Date") })
                }
                Row(Modifier.fillMaxWidth(), Arrangement.Center, Alignment.CenterVertically) {
                    IconButton(onClick = { go(page - 1) }, enabled = page > 1) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous page")
                    }
                    Text("Page $page / $count", style = MaterialTheme.typography.labelSmall)
                    IconButton(onClick = { go(page + 1) }, enabled = page < count) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next page")
                    }
                    TextButton(
                        onClick = { save(); store.addPage(id); count = store.pageCount(id); go(count) },
                        enabled = count < MAX_PAGES
                    ) { Text("+ Page") }
                }
            }
        }
    }

    if (picking) LinkPicker(store, edit.faces, { picking = false }) { tnote, tpage, word, idx ->
        save()
        store.addBox(id, uid, tnote, tpage, word, idx, edit.anchorAt(40))
        boxes = store.boxes(uid)
        picking = false
    }
    if (naming) AlertDialog(
        onDismissRequest = { naming = false },
        title = { Text("Folder name") },
        text = { OutlinedTextField(folder, { folder = it.take(30) }, singleLine = true) },
        confirmButton = { TextButton({ store.setFolder(id, folder.trim()); naming = false }) { Text("Save") } }
    )
    if (confirm.isNotEmpty()) Confirm("This $confirm will be erased from storage.", { confirm = "" }) {
        if (confirm == "note") {
            dirty = false; store.deleteForever(id); onClose()
        } else {
            save()
            store.deletePage(id, page)
            count = store.pageCount(id)
            page = minOf(page, count)
            show()
        }
        cleanImages(context, store)        
        confirm = ""
    }
}
