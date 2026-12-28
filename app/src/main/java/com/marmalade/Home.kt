package com.marmalade

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.staggeredgrid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

val NOTE_COLORS = listOf(Color(0xFFFF8A3D), Color(0xFFFFFFFF), Color(0xFFFFC93C), Color(0xFF6BCB77), Color(0xFF6AA9FF), Color(0xFFD38CFF))

@Composable
fun Home(store: NoteStore, onOpen: (Long) -> Unit, onSettings: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var trash by remember { mutableStateOf(false) }
    var grid by remember { mutableStateOf(true) }
    var folder by remember { mutableStateOf("") }
    var version by remember { mutableIntStateOf(0) }
    var doomed by remember { mutableStateOf<Long?>(null) }
    val all = remember(query, trash, version) { store.list(trash, query) }
    val folders = all.map { it.folder }.filter { it.isNotEmpty() }.distinct().sorted()
    val notes = all.filter { trash || folder.isEmpty() || it.folder == folder }
    val context = LocalContext.current
    // Tange comes out whether or not notifications are allowed
    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        toggleTange(context)
    }

    BackHandler(trash) { trash = false }

    Scaffold(
        floatingActionButton = {
            if (!trash) ExtendedFloatingActionButton(
                onClick = { onOpen(store.create()) },
                icon = { Icon(Icons.Default.Add, null) },
                text = { Text("New note") }
            )
        }
    ) { pad ->
        Column(Modifier.padding(pad).padding(horizontal = 16.dp)) {
            Column(
                Modifier.fillMaxWidth().padding(vertical = 8.dp)
                    .background(
                        Brush.linearGradient(listOf(Color(0xFFF26B1D), Color(0xFFFFA45C))),
                        RoundedCornerShape(28.dp)
                    ).padding(20.dp)
            ) {
                Text(if (trash) "Trash" else "Marmalade", color = Color(0xFF1F1A17), style = MaterialTheme.typography.headlineSmall)
                Text("${notes.size} notes", color = Color(0xFF1F1A17), style = MaterialTheme.typography.labelSmall)
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    val ink = ButtonDefaults.textButtonColors(contentColor = Color(0xFF1F1A17))
                    TextButton({
                        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                            != PackageManager.PERMISSION_GRANTED
                        ) askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
                        else toggleTange(context)
                    }, colors = ink) { Text("Tange") }
                    TextButton({ grid = !grid }, colors = ink) { Text(if (grid) "List" else "Grid") }
                    TextButton({ trash = !trash }, colors = ink) { Text(if (trash) "Notes" else "Trash") }
                    TextButton(onSettings, colors = ink) { Text("Fonts") }
                    BackupButton(store, ink)
                    ImportButton(store, ink, version) { version++ }
                }
            }
            OutlinedTextField(
                query, { query = it }, Modifier.fillMaxWidth(),
                placeholder = { Text("Search notes") },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                shape = RoundedCornerShape(50), singleLine = true
            )
            if (!trash) Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                FilterChip(folder.isEmpty(), { folder = "" }, { Text("All") })
                folders.forEach { FilterChip(folder == it, { folder = it }, { Text(it) }) }
            }
            LazyVerticalStaggeredGrid(
                StaggeredGridCells.Fixed(if (grid) 2 else 1),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalItemSpacing = 10.dp,
                contentPadding = PaddingValues(top = 8.dp, bottom = 96.dp)
            ) {
                items(notes, key = { it.id }) { n ->
                    Card(
                        Modifier.fillMaxWidth().clickable(enabled = !trash) { onOpen(n.id) },
                        shape = RoundedCornerShape(22.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = lerp(MaterialTheme.colorScheme.surfaceVariant, NOTE_COLORS[n.color], 0.3f)
                        )
                    ) {
                        Column(Modifier.padding(16.dp)) {
                            if (n.pinned) Text("★ PINNED", style = MaterialTheme.typography.labelSmall)
                            Text(n.title.ifBlank { "Untitled" }, style = MaterialTheme.typography.titleMedium)
                            Text(n.preview.replace("\uFFFC", "").trim(), maxLines = 5, overflow = TextOverflow.Ellipsis)
                            if (n.folder.isNotEmpty()) Text("# ${n.folder}", style = MaterialTheme.typography.labelSmall)
                            if (trash) Column {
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
