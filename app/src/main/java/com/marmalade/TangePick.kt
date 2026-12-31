package com.marmalade

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.Color
import java.io.File

// Carries what you picked back to Tange's paper
object TangePick {
    var onLink: ((Long, Long, String, Int) -> Unit)? = null
    var onImage: ((Int) -> Unit)? = null
    var onDone: (() -> Unit)? = null
}

class TangePickActivity : ComponentActivity() {
    private lateinit var store: NoteStore
    private var left = false
    private val handler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = NoteStore(applicationContext)
        imageDir = File(filesDir, "images")
        val wantsImage = intent.getBooleanExtra("image", false)
        val noteId = intent.getLongExtra("note", 0L)
        if (noteId == 0L) {
            finish()
            return
        }
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFFFF8A3D))) {
                if (wantsImage) {
                    val share = rememberShare(store, noteId, {}, { 0 }) { image ->
                        TangePick.onImage?.invoke(image)
                        finish()
                    }
                    LaunchedEffect(Unit) { share("image") }
                } else {
                    LinkPicker(store, loadFaces(this), { finish() }) { note, page, word, index ->
                        TangePick.onLink?.invoke(note, page, word, index)
                        finish()
                    }
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        left = true
    }

    // Back from the gallery without choosing anything
    override fun onResume() {
        super.onResume()
        if (left && intent.getBooleanExtra("image", false)) handler.postDelayed({ finish() }, 600)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (isFinishing) {
            TangePick.onDone?.invoke()
            TangePick.onDone = null
            TangePick.onLink = null
            TangePick.onImage = null
        }
        store.close()
        super.onDestroy()
    }
}
