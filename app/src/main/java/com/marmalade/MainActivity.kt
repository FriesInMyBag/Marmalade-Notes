@file:OptIn(ExperimentalMaterial3Api::class)

package com.marmalade

import android.graphics.Typeface
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val store = NoteStore(applicationContext)
        setContent {
            var fonts by remember { mutableStateOf(loadFonts(this)) }
            var open by remember { mutableStateOf<Long?>(null) }
            var settings by remember { mutableStateOf(false) }
            MarmaladeTheme(fonts) {
                val id = open
                when {
                    settings -> Settings(onFontsChanged = { fonts = loadFonts(this) }) { settings = false }
                    id != null -> Editor(store, id, fonts) { open = null }
                    else -> Home(store, { open = it }, { settings = true })
                }
            }
        }
    }
}

@Composable
fun Confirm(message: String, onNo: () -> Unit, onYes: () -> Unit) = AlertDialog(
    onDismissRequest = onNo,
    title = { Text("Are you sure?") },
    text = { Text(message) },
    confirmButton = { TextButton(onClick = onYes) { Text("Delete forever") } },
    dismissButton = { TextButton(onClick = onNo) { Text("Cancel") } }
)

@Composable
fun Home(store: NoteStore, onOpen: (Long) -> Unit, onSettings: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var trash by remember { mutableStateOf(false) }
    var version by remember { mutableIntStateOf(0) }
    var doomed by remember { mutableStateOf<Long?>(null) }
    val notes = remember(query, trash, version) { store.list(trash, query) }

    BackHandler(trash) { trash = false }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (trash) "Trash" else "Marmalade") },
                actions = {
                    IconButton(onClick = { trash = !trash }) {
                        Icon(if (trash) Icons.Default.Home else Icons.Default.Delete, "Trash")
                    }
                    IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, "Settings") }
                }
            )
        },
        floatingActionButton = {
            if (!trash) FloatingActionButton(onClick = { onOpen(store.create()) }) {
                Icon(Icons.Default.Add, "New note")
            }
        }
    ) { pad ->
        Column(Modifier.padding(pad).padding(horizontal = 16.dp)) {
            OutlinedTextField(
                query, { query = it }, Modifier.fillMaxWidth(),
                placeholder = { Text("Search notes") },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                singleLine = true
            )
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(top = 12.dp, bottom = 96.dp)
            ) {
                items(notes, key = { it.id }) { n ->
                    Card(Modifier.fillMaxWidth().clickable(enabled = !trash) { onOpen(n.id) }) {
                        Column(Modifier.padding(16.dp)) {
                            if (n.pinned) Text("PINNED", style = MaterialTheme.typography.labelSmall)
                            Text(n.title.ifBlank { "Untitled" }, style = MaterialTheme.typography.titleMedium)
                            Text(n.preview, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (trash) Row {
                                TextButton(onClick = { store.trash(n.id, false); version++ }) { Text("Restore") }
                                TextButton(onClick = { doomed = n.id }) { Text("Delete forever") }
                            }
                        }
                    }
                }
            }
        }
    }
    doomed?.let { id ->
        Confirm("This note and all its pages will be erased from storage.", { doomed = null }) {
            store.deleteForever(id); doomed = null; version++
        }
    }
}

@Composable
fun Editor(store: NoteStore, id: Long, fonts: List<FontFamily>, onClose: () -> Unit) {
    val context = LocalContext.current
    val start = remember { store.note(id) }
    var title by remember { mutableStateOf(start.title) }
    var font by remember { mutableIntStateOf(start.font) }
    var pinned by remember { mutableStateOf(start.pinned) }
    var page by remember { mutableIntStateOf(1) }
    var count by remember { mutableIntStateOf(store.pageCount(id)) }
    var text by remember { mutableStateOf(store.page(id, 1)) }
    var dirty by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf("") }

    fun save() {
        if (dirty) { store.save(id, title, font, page, text); dirty = false }
    }
    fun go(n: Int) { save(); page = n; text = store.page(id, n) }
    fun close() {
        save()
        if (title.isBlank() && count == 1 && text.isBlank()) store.deleteForever(id)
        onClose()
    }

    LaunchedEffect(title, text, font) { delay(600); save() }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { save() }
    BackHandler { close() }

    val clear = TextFieldDefaults.colors(
        focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent
    )

    Scaffold(
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = {
                    IconButton(onClick = { close() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                },
                actions = {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Menu") }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text(if (pinned) "Unpin" else "Pin") }, {
                            pinned = !pinned; store.pin(id, pinned); menu = false
                        })
                        DropdownMenuItem({ Text("Move to trash") }, {
                            save(); store.trash(id, true); menu = false; onClose()
                        })
                        if (count > 1) DropdownMenuItem({ Text("Delete this page forever") }, {
                            confirm = "page"; menu = false
                        })
                        DropdownMenuItem({ Text("Delete note forever") }, {
                            confirm = "note"; menu = false
                        })
                    }
                }
            )
        },
        bottomBar = {
            Row(
                Modifier.fillMaxWidth().navigationBarsPadding().imePadding(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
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
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            TextField(
                title, { title = it.take(200); dirty = true }, Modifier.fillMaxWidth(),
                placeholder = { Text("Title") },
                textStyle = MaterialTheme.typography.headlineSmall, colors = clear
            )
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SLOT_NAMES.forEachIndexed { i, name ->
                    FilterChip(font == i, { font = i; dirty = true }, { Text(name, fontFamily = fonts[i]) })
                }
            }
            Text(
                "${text.length} / $MAX_CHARS characters",
                Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.labelSmall
            )
            TextField(
                text,
                {
                    if (it.length <= MAX_CHARS) { text = it; dirty = true }
                    else Toast.makeText(context, "Page limit reached. Add a new page.", Toast.LENGTH_SHORT).show()
                },
                Modifier.fillMaxWidth().weight(1f),
                placeholder = { Text("Start writing...") },
                textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = fonts[font]),
                colors = clear
            )
        }
    }

    if (confirm.isNotEmpty()) Confirm("This $confirm will be erased from storage.", { confirm = "" }) {
        if (confirm == "note") {
            store.deleteForever(id); onClose()
        } else {
            save()
            store.deletePage(id, page)
            count = store.pageCount(id)
            page = minOf(page, count)
            text = store.page(id, page)
        }
        confirm = ""
    }
}

@Composable
fun Settings(onFontsChanged: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    var slot by remember { mutableStateOf("sans") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val ok = runCatching {
                val target = fontFile(context, slot)
                target.parentFile?.mkdirs()
                val temp = java.io.File(context.cacheDir, "temp.ttf")
                context.contentResolver.openInputStream(uri)!!.use { input ->
                    temp.outputStream().use { input.copyTo(it) }
                }
                val valid = Typeface.Builder(temp).build() != null
                if (valid) temp.copyTo(target, overwrite = true)
                temp.delete()
                valid
            }.getOrDefault(false)
            if (ok) onFontsChanged()
            else Toast.makeText(context, "That isn't a usable font file", Toast.LENGTH_SHORT).show()
        }
    }
    BackHandler { onBack() }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Fonts") },
            navigationIcon = {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            }
        )
    }) { pad ->
        Column(Modifier.padding(pad).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SLOTS.forEachIndexed { i, s ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text("${SLOT_NAMES[i]} font", style = MaterialTheme.typography.titleMedium)
                        Row {
                            TextButton(onClick = { slot = s; picker.launch(arrayOf("*/*")) }) { Text("Choose file") }
                            TextButton(onClick = { fontFile(context, s).delete(); onFontsChanged() }) { Text("Reset") }
                        }
                    }
                }
            }
        }
    }
}
