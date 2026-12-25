@file:OptIn(ExperimentalMaterial3Api::class)

package com.marmalade

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date

@Composable
fun Editor(
    store: NoteStore, target: Target,
    onFollow: (Int, Target) -> Unit, onClose: () -> Unit
) {
    val id = target.note
    val context = LocalContext.current
    val start = remember { store.note(id) }
    var page by remember { mutableIntStateOf(target.page.coerceIn(1, store.pageCount(id))) }
    var count by remember { mutableIntStateOf(store.pageCount(id)) }
    var title by remember { mutableStateOf(start.title) }
    var pinned by remember { mutableStateOf(start.pinned) }
    var folder by remember { mutableStateOf(start.folder) }
    var color by remember { mutableIntStateOf(start.color) }
    var rev by remember { mutableIntStateOf(0) }
    var length by remember { mutableIntStateOf(0) }
    var total by remember { mutableIntStateOf(0) }
    var fmt by remember { mutableIntStateOf(start.font) }
    var uid by remember { mutableLongStateOf(0L) }
    var boxes by remember { mutableStateOf(emptyList<LinkBox>()) }
    var menu by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf("") }
    var picking by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    var dirty by remember { mutableStateOf(false) }
    val edit = remember { RichEditText(context).apply { current = start.font } }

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
            dirty = false
        }
    }
    fun go(n: Int) { save(); page = n; show() }
    fun close() {
        save()
        if (title.isBlank() && count == 1 && edit.length() == 0 && store.boxCount(id) == 0) store.deleteForever(id)
        onClose()
    }
    fun act(action: () -> Unit) { action(); fmt = edit.current }

    remember {
        edit.changed = { dirty = true; rev++; measure() }
        show()
    }
    LaunchedEffect(Unit) { if (target.word > 0) edit.jumpTo(target.word) }
    LaunchedEffect(title, rev) { delay(600); save() }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { save() }
    BackHandler { close() }

    val ink = MaterialTheme.colorScheme.onSurface.toArgb()

    Scaffold(
        topBar = {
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
        },
        bottomBar = {
            Column(Modifier.navigationBarsPadding().imePadding()) {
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
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            TextField(
                title, { title = it.take(200); dirty = true }, Modifier.fillMaxWidth(),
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
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                val w = constraints.maxWidth
                val h = constraints.maxHeight
                AndroidView(
                    factory = { edit },
                    modifier = Modifier.fillMaxSize(),
                    update = { it.setTextColor(ink); it.setHintTextColor((ink and 0x00FFFFFF) or 0x66000000) }
                )
                boxes.forEach { box ->
                    key(box.id) {
                        LinkCard(
                            store, box, w, h,
                            beforeFlip = { save() },
                            onOpen = { n, word ->
                                save()
                                if (box.tnote == id) {
                                    go(n)
                                    if (word > 0) edit.jumpTo(word)
                                } else onFollow(page, Target(box.tnote, n, word))
                            },
                            onDelete = { store.deleteBox(box.id); boxes = store.boxes(uid) }
                        )
                    }
                }
            }
        }
    }

    if (picking) LinkPicker(store, { picking = false }) { tnote, tpage, word, idx ->
        store.addBox(id, uid, tnote, tpage, word, idx)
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
        confirm = ""
    }
}
