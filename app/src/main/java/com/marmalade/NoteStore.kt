package com.marmalade

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

const val MAX_CHARS = 10_000
const val MAX_PAGES = 300

data class Note(
    val id: Long, val title: String, val font: Int,
    val pinned: Boolean, val preview: String
)

class NoteStore(context: Context) : SQLiteOpenHelper(context, "notes.db", null, 1) {

    override fun onConfigure(db: SQLiteDatabase) {
        db.disableWriteAheadLogging()
        // Overwrite deleted data with zeros
        db.rawQuery("PRAGMA secure_delete = ON", null).use { it.moveToFirst() }
        db.rawQuery("PRAGMA journal_mode = DELETE", null).use { it.moveToFirst() }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE notes(id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT, font INTEGER, pinned INTEGER, trashed INTEGER, updated INTEGER)")
        db.execSQL("CREATE TABLE pages(note INTEGER, num INTEGER, text TEXT, PRIMARY KEY(note, num))")
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {}

    fun create(): Long {
        val id = writableDatabase.insert("notes", null, ContentValues().apply {
            put("title", ""); put("font", 0); put("pinned", 0)
            put("trashed", 0); put("updated", System.currentTimeMillis())
        })
        writableDatabase.execSQL("INSERT INTO pages VALUES(?, 1, '')", arrayOf(id))
        return id
    }

    fun list(trashed: Boolean, q: String): List<Note> {
        val sql = """SELECT id, title, font, pinned,
            (SELECT substr(text, 1, 120) FROM pages WHERE note = notes.id AND num = 1)
            FROM notes WHERE trashed = ? AND (? = '' OR instr(lower(title), lower(?)) > 0
            OR EXISTS(SELECT 1 FROM pages WHERE note = notes.id AND instr(lower(text), lower(?)) > 0))
            ORDER BY pinned DESC, updated DESC"""
        val args = arrayOf(if (trashed) "1" else "0", q, q, q)
        return readableDatabase.rawQuery(sql, args).use { c ->
            buildList {
                while (c.moveToNext()) add(
                    Note(c.getLong(0), c.getString(1), c.getInt(2), c.getInt(3) == 1, c.getString(4) ?: "")
                )
            }
        }
    }

    fun note(id: Long): Note =
        readableDatabase.rawQuery("SELECT title, font, pinned FROM notes WHERE id = ?", arrayOf("$id")).use {
            it.moveToFirst()
            Note(id, it.getString(0), it.getInt(1), it.getInt(2) == 1, "")
        }

    fun page(id: Long, num: Int): String =
        readableDatabase.rawQuery("SELECT text FROM pages WHERE note = ? AND num = ?", arrayOf("$id", "$num")).use {
            if (it.moveToFirst()) it.getString(0) else ""
        }

    fun pageCount(id: Long): Int =
        readableDatabase.rawQuery("SELECT COUNT(*) FROM pages WHERE note = ?", arrayOf("$id")).use {
            it.moveToFirst(); it.getInt(0)
        }

    fun save(id: Long, title: String, font: Int, num: Int, text: String) {
        writableDatabase.execSQL(
            "UPDATE notes SET title = ?, font = ?, updated = ? WHERE id = ?",
            arrayOf(title, font, System.currentTimeMillis(), id)
        )
        writableDatabase.execSQL("UPDATE pages SET text = ? WHERE note = ? AND num = ?", arrayOf(text, id, num))
    }

    fun addPage(id: Long) {
        val next = pageCount(id) + 1
        if (next <= MAX_PAGES) writableDatabase.execSQL("INSERT INTO pages VALUES(?, ?, '')", arrayOf(id, next))
    }

    fun deletePage(id: Long, num: Int) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.execSQL("DELETE FROM pages WHERE note = ? AND num = ?", arrayOf(id, num))
            db.execSQL("UPDATE pages SET num = -(num - 1) WHERE note = ? AND num > ?", arrayOf(id, num))
            db.execSQL("UPDATE pages SET num = -num WHERE note = ? AND num < 0", arrayOf(id))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        db.execSQL("VACUUM")
    }

    fun pin(id: Long, value: Boolean) =
        writableDatabase.execSQL("UPDATE notes SET pinned = ? WHERE id = ?", arrayOf(if (value) 1 else 0, id))

    fun trash(id: Long, value: Boolean) =
        writableDatabase.execSQL("UPDATE notes SET trashed = ? WHERE id = ?", arrayOf(if (value) 1 else 0, id))

    fun deleteForever(id: Long) {
        writableDatabase.execSQL("DELETE FROM pages WHERE note = ?", arrayOf(id))
        writableDatabase.execSQL("DELETE FROM notes WHERE id = ?", arrayOf(id))
        writableDatabase.execSQL("VACUUM") // rebuild the file and free the space
    }
}
