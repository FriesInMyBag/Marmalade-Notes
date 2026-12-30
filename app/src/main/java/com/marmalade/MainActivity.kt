@file:OptIn(ExperimentalMaterial3Api::class)

package com.marmalade

import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

data class Target(val note: Long, val page: Int = 1, val word: Int = 0)

class MainActivity : ComponentActivity() {
    // A note that something outside the app asked to open
    private var request by mutableStateOf<Target?>(null)

    private fun read(intent: Intent) {
        val note = intent.getLongExtra("note", 0L)
        if (note > 0) request = Target(note, intent.getIntExtra("page", 1))
        intent.removeExtra("note")
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        read(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val store = NoteStore(applicationContext)
        if (savedInstanceState == null) read(intent)
        setContent {
            var fonts by remember { mutableStateOf(loadFonts(this)) }
            var stack by remember { mutableStateOf(listOf<Target>()) }
            var settings by remember { mutableStateOf(false) }
            LaunchedEffect(request) {
                request?.let {
                    if (store.exists(it.note)) {
                        settings = false
                        stack = listOf(it)
                    }
                    request = null
                }
            }
            MarmaladeTheme(fonts) {
                val top = stack.lastOrNull()
                when {
                    settings -> Settings(onFontsChanged = { fonts = loadFonts(this) }) { settings = false }
                    top != null -> key(stack.size, top) {
                        Editor(
                            store, top,
                            onFollow = { page, next -> stack = stack.dropLast(1) + top.copy(page = page, word = 0) + next },
                            onClose = { stack = stack.dropLast(1).filter { store.exists(it.note) } }
                        )
                    }
                    else -> Home(store, { stack = listOf(Target(it)) }, { settings = true })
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
