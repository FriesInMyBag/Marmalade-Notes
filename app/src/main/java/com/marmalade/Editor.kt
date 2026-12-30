@file:OptIn(ExperimentalMaterial3Api::class)

package com.marmalade

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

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
    val isTange = remember { prefs.getLong("tangeNote", 0L) == id }
    val imported = remember { context.getSharedPreferences("imported", Context.MODE_PRIVATE).getBoolean("$id", false) }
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
    var boxMenu by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf("") }
    var picking by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    var dirty by remember { mutableStateOf(false) }
    var finding by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var replacement by remember { mutableStateOf("") }
    var hideTop by remember { mutableStateOf(prefs.getBoolean("hideTop", false)) }
    var hideBottom by remember { mutableStateOf(prefs.getBoolean("hideBottom", false)) }
    var line by remember { mutableStateOf("") }
    var sizing by remember { mutableStateOf(false) }
    var textSize by remember { mutableIntStateOf(NORMAL_SIZE) }
    var people by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    var pending by remember { mutableStateOf<Command?>(null) }
    var duplicate by remember { mutableStateOf("") }
    var out by remember { mutableStateOf(TangeService.out) }
    var pull by remember { mutableStateOf(Offset.Zero) }
    val apps = remember { lazy { installedApps(context) } }
    val edit = remember {
        RichEditText(context).apply {
            current = start.font
            // In his note, what was written with him shows white
            tangeInk = if (isTange) android.graphics.Color.WHITE else 0
        }
    }
    val noteTange = remember {
        TangeView(context, (10 * context.resources.displayMetrics.density).toInt(), 0)
    }
    val lookAway = remember { Runnable { noteTange.look(0, 0) } }
    val lookAtCursor = remember {
        Runnable {
            val layout = edit.layout
            if (layout != null && noteTange.isAttachedToWindow) {
                val at = edit.selectionStart.coerceIn(0, edit.length())
                val editSpot = IntArray(2)
                val tangeSpot = IntArray(2)
                edit.getLocationOnScreen(editSpot)
                noteTange.getLocationOnScreen(tangeSpot)
                val x = editSpot[0] + edit.totalPaddingLeft - edit.scrollX + layout.getPrimaryHorizontal(at)
                val y = editSpot[1] + edit.totalPaddingTop - edit.scrollY +
                    layout.getLineBaseline(layout.getLineForOffset(at))
                // Direction from his eyes to the cursor
                val dx = x - (tangeSpot[0] + noteTange.cell * 5.5f)
                val dy = y - (tangeSpot[1] + noteTange.cell * 4.5f)
                val near = noteTange.cell * 2
                noteTange.look(
                    if (dx > near) 1 else if (dx < -near) -1 else 0,
                    if (dy > near) 1 else if (dy < -near) -1 else 0
                )
                noteTange.removeCallbacks(lookAway)
                noteTange.postDelayed(lookAway, 4000)
            }
        }
    }
    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        toggleTange(context)
    }

    fun toast(message: String) = Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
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
            if (isTange) TangeLink.loadPaper?.invoke()
        }
    }
    // Something was written on Tange's paper
    fun reload() {
        count = store.pageCount(id)
        page = page.coerceAtMost(count)
        val p = store.page(id, page)
        if (!dirty && (p.text != edit.text.toString() || p.spans != edit.encode())) {
            val at = edit.selectionStart
            show()
            edit.setSelection(at.coerceIn(0, edit.length()))
        }
    }
    val saver = remember { Runnable { save(); measure() } }
    fun later() {
        dirty = true
        edit.removeCallbacks(saver)
        edit.postDelayed(saver, 800)
    }
    // Waits a moment so the text and Tange have finished moving
    fun watch() {
        if (!isTange) return
        edit.removeCallbacks(lookAtCursor)
        edit.postDelayed(lookAtCursor, 60)
    }
    fun go(n: Int) { save(); page = n; show() }
    fun close() {
        save()
        if (!isTange && title.isBlank() && count == 1 && edit.length() == 0 && store.boxCount(id) == 0) {
            store.deleteForever(id)
        }
        onClose()
    }
    fun act(action: () -> Unit) { action(); fmt = edit.current }
    fun setSize(value: Int) {
        textSize = value.coerceIn(10, 48)
        act { edit.resize(textSize) }
    }
    fun named(name: String) = store.list(false, "").firstOrNull { it.title.equals(name, true) }
    fun open(note: Long) {
        save()
        if (note == id) toast("You're already in that note") else onFollow(page, Target(note))
    }
    fun make(name: String) {
        val made = store.create()
        store.save(made, name, 1, "", "")
        open(made)
    }
    fun noteCommand(arg: String) {
        save()
        if (arg.startsWith("add/", true)) {
            val name = arg.drop(4).trim().take(200)
            if (named(name) == null) make(name) else duplicate = name
        } else {
            val found = named(arg)
            if (found == null) toast("No note called $arg") else open(found.id)
        }
    }
    fun bringOut() {
        save()
        if (TangeService.out) toast("Tange is already out")
        else if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
        else toggleTange(context)
    }
    fun sendHome() {
        context.stopService(Intent(context, TangeService::class.java))
    }
    // There is only ever one Tange's Note
    fun tangeCommand() {
        save()
        if (isTange) {
            bringOut()
            return
        }
        val old = prefs.getLong("tangeNote", 0L)
        if (store.list(true, "").any { it.id == old }) store.trash(old, false)
        if (old != 0L && store.exists(old)) open(old)
        else {
            val made = store.create()
            store.save(made, "Tange's Note", 1, "", "")
            prefs.edit().putLong("tangeNote", made).apply()
            open(made)
        }
    }
    fun runLine(at: Int) {
        val command = parseCommand(edit.lineAt(at)) ?: return
        when {
            command.name == "tange" -> tangeCommand()
            command.name == "calc" -> calculate(command.arg)?.let { edit.answer(at, it) }
            command.name == "note" -> noteCommand(command.arg)
            imported -> pending = command
            else -> { save(); launchCommand(context, command) }
        }
    }
    fun findNext() {
        if (query.isEmpty()) return
        save()
        val from = maxOf(edit.selectionStart, edit.selectionEnd).coerceAtLeast(0)
        for (step in 0..count) {
            val n = (page - 1 + step) % count + 1
            val text = if (step == 0) edit.text.toString() else store.page(id, n).text
            val at = text.indexOf(query, if (step == 0) from else 0, true)
            if (at >= 0) {
                if (n != page) go(n)
                edit.select(at, at + query.length)
                return
            }
        }
        toast("Not found")
    }
    fun replaceEverywhere() {
        if (query.isEmpty()) return
        save()
        var done = 0
        var skipped = 0
        for (n in 1..count) {
            val p = store.page(id, n)
            val result = replaceAll(p.text, decode(p.spans, p.text.length, start.font), query, replacement)
            if (result.hits.isEmpty()) continue
            if (result.text.length > MAX_CHARS) { skipped++; continue }
            store.save(id, title, n, result.text, encodeFormats(result.formats))
            store.boxes(p.uid).forEach { box ->
                box.anchor += result.hits.count { it + query.length <= box.anchor } * (replacement.length - query.length)
                store.moveBox(box)
            }
            done += result.hits.size
        }
        show()
        if (isTange) TangeLink.loadPaper?.invoke()
        toast("Replaced $done" + if (skipped > 0) ". $skipped full pages skipped" else "")
    }
    val share = rememberShare(store, id, { save() }, { edit.width }) { image ->
        save()
        store.addBox(id, uid, 0, 0, "", image, edit.anchorAt(40))
        boxes = store.boxes(uid)
    }
    val askContacts = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) people = contacts(context) else toast("You can still type the number")
    }

    remember {
        edit.changed = { later(); tick++; line = edit.cursorLine(); watch() }
        edit.cursorChanged = { line = edit.cursorLine(); watch() }
        edit.onRun = { runLine(it) }
        edit.moved = { tick++ }
        edit.edited = { at, removed, added ->
            boxes.forEach {
                if (it.anchor >= at + removed) it.anchor += added - removed
                else if (it.anchor > at) it.anchor = at
            }
        }
        show()
    }
    LaunchedEffect(Unit) {
        if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) {
            people = contacts(context)
        }
        if (target.word > 0) edit.jumpTo(target.word)
    }
    if (isTange) LaunchedEffect(Unit) {
        while (true) {
            out = TangeService.out
            delay(300)
        }
    }
    DisposableEffect(Unit) {
        if (isTange) {
            TangeLink.saveApp = { save() }
            TangeLink.loadApp = { reload() }
        }
        onDispose {
            save()
            if (isTange) {
                TangeLink.saveApp = null
                TangeLink.loadApp = null
            }
            edit.removeCallbacks(saver)
            edit.removeCallbacks(lookAtCursor)
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { save() }
    BackHandler { if (finding) finding = false else if (sizing) sizing = false else close() }

    val suggestions = remember(line, people) {
        tips(line, { apps.value }, people) {
            store.list(false, "").map { it.title }.filter { it.isNotBlank() }
        }
    }

    // Tange's Note is always black with orange writing
    val orange = Color(0xFFFF8A3D)
    val colors = if (!isTange) MaterialTheme.colorScheme else darkColorScheme(
        primary = orange, onPrimary = Color.Black,
        background = Color.Black, onBackground = orange,
        surface = Color.Black, onSurface = orange,
        surfaceVariant = Color(0xFF1A1A1A), onSurfaceVariant = orange,
        surfaceContainer = Color(0xFF1A1A1A), surfaceContainerHigh = Color(0xFF1A1A1A),
        surfaceContainerHighest = Color(0xFF1A1A1A),
        secondaryContainer = Color(0xFF4A2A14), onSecondaryContainer = orange
    )
    MaterialTheme(colorScheme = colors) {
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
                                item("Find and replace") { finding = true }
                                item(if (pinned) "Unpin" else "Pin") { pinned = !pinned; store.pin(id, pinned) }
                                item("Folder") { naming = true }
                                item("Change color") { color = (color + 1) % NOTE_COLORS.size; store.setColor(id, color) }
                                item("Export Marmalade file") { share("json") }
                                item("Export PDF") { share("pdf") }
                                item("Share as text") {
                                    save()
                                    val all = (1..count).joinToString("\n\n") { store.page(id, it).text }.replace("\uFFFC", "")
                                    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                                        .putExtra(Intent.EXTRA_TEXT, "$title\n\n$all".take(100_000))
                                    context.startActivity(Intent.createChooser(send, "Share note"))
                                }
                                item("Move to trash") {
                                    save()
                                    if (isTange) sendHome()
                                    store.trash(id, true)
                                    onClose()
                                }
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

                if (finding) Column(Modifier.padding(horizontal = 12.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(query, { query = it }, Modifier.weight(1f), placeholder = { Text("Find") }, singleLine = true)
                        OutlinedTextField(replacement, { replacement = it }, Modifier.weight(1f), placeholder = { Text("Replace") }, singleLine = true)
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        TextButton({ findNext() }) { Text("Next") }
                        TextButton({ edit.swap(query, replacement); findNext() }) { Text("Replace") }
                        TextButton({ replaceEverywhere() }) { Text("Replace all") }
                        TextButton({ finding = false }) { Text("Close") }
                    }
                }

                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).clipToBounds()) {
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
                                store, box, edit, { tick }, w,
                                beforeFlip = { save() },
                                onOpen = { n, word ->
                                    save()
                                    if (box.tnote == id) {
                                        go(n)
                                        if (word > 0) edit.jumpTo(word)
                                    } else onFollow(page, Target(box.tnote, n, word))
                                },
                                onDelete = {
                                    save()
                                    store.deleteBox(box.id)
                                    boxes = store.boxes(uid)
                                    cleanImages(context, store)
                                }
                            )
                        }
                    }
                    if (isTange) {
                        val density = LocalDensity.current
                        val tw = noteTange.cell * 11
                        val th = noteTange.cell * 10
                        val wide = with(density) { tw.toDp() }
                        val tall = with(density) { th.toDp() }
                        // Middle of the page, or just under the text once it reaches him
                        fun place(): IntOffset {
                            tick
                            val textBottom = (edit.layout?.height ?: 0) + edit.totalPaddingTop - edit.scrollY
                            val y = maxOf((h - th) / 2, textBottom).coerceAtMost((h - th).coerceAtLeast(0))
                            return IntOffset((w - tw) / 2, y)
                        }
                        if (out) Column(
                            Modifier.offset { place() }.size(wide, tall),
                            Arrangement.Center, Alignment.CenterHorizontally
                        ) {
                            Text("Tange is out", style = MaterialTheme.typography.labelSmall)
                            TextButton({ sendHome() }) { Text("Call back") }
                        } else Box(
                            Modifier
                                .offset { place() + IntOffset(pull.x.roundToInt(), pull.y.roundToInt()) }
                                .size(wide, tall)
                                .pointerInput(Unit) { detectTapGestures { noteTange.pet() } }
                                .pointerInput(Unit) {
                                    detectDragGestures(
                                        onDragEnd = {
                                            if (pull.getDistance() > 60.dp.toPx()) bringOut()
                                            pull = Offset.Zero
                                            noteTange.look(0, 0)
                                        },
                                        onDragCancel = {
                                            pull = Offset.Zero
                                            noteTange.look(0, 0)
                                        }
                                    ) { change, amount ->
                                        change.consume()
                                        pull += amount
                                        noteTange.look(
                                            if (amount.x > 2) 1 else if (amount.x < -2) -1 else 0,
                                            if (amount.y > 2) 1 else if (amount.y < -2) -1 else 0
                                        )
                                    }
                                }
                        ) {
                            AndroidView(factory = {
                                // Detach from last time, or the app crashes when he returns
                                (noteTange.parent as? ViewGroup)?.removeView(noteTange)
                                noteTange
                            })
                        }
                    }
                }

                if (suggestions.isNotEmpty()) CommandPanel(suggestions) { tip ->
                    if (tip.askContacts) askContacts.launch(Manifest.permission.READ_CONTACTS)
                    else edit.replaceCursorLine(tip.line, tip.back)
                }
                if (sizing) Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton({ setSize(textSize - 1) }) { Text("−") }
                    Slider(
                        textSize.toFloat(), { setSize(it.roundToInt()) },
                        Modifier.weight(1f), valueRange = 10f..48f
                    )
                    TextButton({ setSize(textSize + 1) }) { Text("+") }
                    Text("$textSize")
                    TextButton({ sizing = false }) { Text("Close") }
                }
                Handle(1f, { setBottom(it) }) { setBottom(!hideBottom) }
                if (!hideBottom) {
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                        Arrangement.spacedBy(6.dp), Alignment.CenterVertically
                    ) {
                        Box {
                            AssistChip({ boxMenu = true }, { Text("＋ Box") })
                            DropdownMenu(boxMenu, { boxMenu = false }) {
                                DropdownMenuItem({ Text("Link") }, { boxMenu = false; save(); picking = true })
                                DropdownMenuItem({ Text("Image") }, { boxMenu = false; share("image") })
                            }
                        }
                        SLOT_NAMES.forEachIndexed { i, name ->
                            FilterChip(fmt and FONT_MASK == i, { act { edit.style(FONT_MASK, i) } }, { Text(name) })
                        }
                        FilterChip(sizing, { textSize = edit.sizeHere(); sizing = !sizing }, { Text("Size") })
                        listOf("B" to BOLD, "I" to ITALIC, "U" to UNDER, "S" to STRIKE).forEach { (name, bit) ->
                            FilterChip(fmt and bit != 0, { act { edit.toggle(bit) } }, { Text(name) })
                        }
                        FilterChip(fmt >= 0, { textSize = NORMAL_SIZE; act { edit.resize(0) } }, { Text("D") })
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
        pending?.let { command ->
            AlertDialog(
                onDismissRequest = { pending = null },
                title = { Text("Run this command?") },
                text = { Text("This note was imported.\n\n${describe(command)}") },
                confirmButton = {
                    TextButton({ pending = null; save(); launchCommand(context, command) }) { Text("Run") }
                },
                dismissButton = { TextButton({ pending = null }) { Text("Cancel") } }
            )
        }
        if (duplicate.isNotEmpty()) AlertDialog(
            onDismissRequest = { duplicate = "" },
            title = { Text("\"$duplicate\" already exists") },
            confirmButton = {
                TextButton({ val found = named(duplicate); duplicate = ""; found?.let { open(it.id) } }) { Text("Open it") }
            },
            dismissButton = {
                TextButton({ val name = duplicate; duplicate = ""; make(name) }) { Text("Make another") }
            }
        )
        if (confirm.isNotEmpty()) Confirm("This $confirm will be erased from storage.", { confirm = "" }) {
            if (confirm == "note") {
                dirty = false
                if (isTange) {
                    sendHome()
                    prefs.edit().remove("tangeNote").apply()
                }
                store.deleteForever(id)
                onClose()
            } else {
                save()
                store.deletePage(id, page)
                count = store.pageCount(id)
                page = minOf(page, count)
                show()
                if (isTange) TangeLink.loadPaper?.invoke()
            }
            cleanImages(context, store)
            confirm = ""
        }
    }
}
