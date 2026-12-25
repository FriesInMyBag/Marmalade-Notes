package com.marmalade

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlin.random.Random

const val MAX_CHARS = 10_000
const val MAX_PAGES = 300

data class Note(
    val id: Long, val title: String, val font: Int, val pinned: Boolean,
    val preview: String, val folder: String, val color: Int
)
data class Page(val uid: Long, val text: String, val spans: String)
class LinkBox(
    val id: Long, var x: Float, var anchor: Int, var dy: Float,
    val tnote: Long, val tpage: Long, val word: String, val idx: Int
)

class NoteStore(context: Context) : SQLiteOpenHelper(context, "notes.db", null, 3) {

    override fun onConfigure(db: SQLiteDatabase) {
        db.disableWriteAheadLogging()
        db.rawQuery("PRAGMA secure_delete = ON", null).use { it.moveToFirst() }
        db.rawQuery("PRAGMA journal_mode = DELETE", null).use { it.moveToFirst() }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE notes(id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT, font INTEGER, pinned INTEGER, trashed INTEGER, updated INTEGER)")
        db.execSQL("CREATE TABLE pages(note INTEGER, num INTEGER, text TEXT, PRIMARY KEY(note, num))")
        version2(db)
        version3(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        if (old < 2) version2(db)
        if (old < 3) version3(db)
    }

    private fun version2(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE notes ADD COLUMN folder TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE notes ADD COLUMN color INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE pages ADD COLUMN spans TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE pages ADD COLUMN uid INTEGER NOT NULL DEFAULT 0")
        db.execSQL("UPDATE pages SET uid = rowid")
        db.execSQL("CREATE TABLE boxes(id INTEGER PRIMARY KEY AUTOINCREMENT, note INTEGER, page INTEGER, x REAL, y REAL, tnote INTEGER, tpage INTEGER, word TEXT, idx INTEGER)")
    }

    private fun version3(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE boxes ADD COLUMN anchor INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE boxes ADD COLUMN dy REAL NOT NULL DEFAULT 0")
        db.execSQL("UPDATE boxes SET dy = y * 400")
    }

    private fun run(sql: String, vararg args: Any) = writableDatabase.execSQL(sql, args)

    private fun number(sql: String, vararg args: Any): Int =
        readableDatabase.rawQuery(sql, args.map { it.toString() }.toTypedArray()).use {
            if (it.moveToFirst()) it.getInt(0) else 0
        }

    fun create(): Long {
        val id = writableDatabase.insert("notes", null, ContentValues().apply {
            put("title", ""); put("font", 0); put("pinned", 0)
            put("trashed", 0); put("updated", System.currentTimeMillis())
        })
        insertPage(id, 1)
        return id
    }

    private fun insertPage(id: Long, num: Int) =
        run("INSERT INTO pages(note, num, text, uid) VALUES(?, ?, '', ?)", id, num, Random.nextLong(1, Long.MAX_VALUE))

    fun list(trashed: Boolean, q: String): List<Note> {
        val sql = """SELECT id, title, font, pinned,
            (SELECT substr(text, 1, 160) FROM pages WHERE note = notes.id AND num = 1), folder, color
            FROM notes WHERE trashed = ? AND (? = '' OR instr(lower(title), lower(?)) > 0
            OR EXISTS(SELECT 1 FROM pages WHERE note = notes.id AND instr(lower(text), lower(?)) > 0))
            ORDER BY pinned DESC, updated DESC"""
        return readableDatabase.rawQuery(sql, arrayOf(if (trashed) "1" else "0", q, q, q)).use { c ->
            buildList {
                while (c.moveToNext()) add(
                    Note(c.getLong(0), c.getString(1), c.getInt(2), c.getInt(3) == 1,
                        c.getString(4) ?: "", c.getString(5), c.getInt(6))
                )
            }
        }
    }

    fun note(id: Long): Note =
        readableDatabase.rawQuery("SELECT title, font, pinned, folder, color FROM notes WHERE id = ?", arrayOf("$id")).use {
            if (it.moveToFirst()) Note(id, it.getString(0), it.getInt(1), it.getInt(2) == 1, "", it.getString(3), it.getInt(4))
            else Note(id, "", 0, false, "", "", 0)
        }

    fun exists(id: Long) = number("SELECT COUNT(*) FROM notes WHERE id = ? AND trashed = 0", id) > 0

    fun page(id: Long, num: Int): Page =
        readableDatabase.rawQuery("SELECT uid, text, spans FROM pages WHERE note = ? AND num = ?", arrayOf("$id", "$num")).use {
            if (it.moveToFirst()) Page(it.getLong(0), it.getString(1), it.getString(2)) else Page(0, "", "")
        }

    fun pageNum(uid: Long) = number("SELECT num FROM pages WHERE uid = ?", uid)

    fun pageCount(id: Long) = number("SELECT COUNT(*) FROM pages WHERE note = ?", id)

    fun save(id: Long, title: String, num: Int, text: String, spans: String) {
        run("UPDATE notes SET title = ?, updated = ? WHERE id = ?", title, System.currentTimeMillis(), id)
        run("UPDATE pages SET text = ?, spans = ? WHERE note = ? AND num = ?", text, spans, id, num)
    }

    fun addPage(id: Long) {
        val next = pageCount(id) + 1
        if (next <= MAX_PAGES) insertPage(id, next)
    }

    fun deletePage(id: Long, num: Int) {
        val uid = page(id, num).uid
        run("DELETE FROM boxes WHERE page = ? OR tpage = ?", uid, uid)
        run("DELETE FROM pages WHERE note = ? AND num = ?", id, num)
        run("UPDATE pages SET num = -(num - 1) WHERE note = ? AND num > ?", id, num)
        run("UPDATE pages SET num = -num WHERE note = ? AND num < 0", id)
        run("VACUUM")
    }

    fun pin(id: Long, value: Boolean) = run("UPDATE notes SET pinned = ? WHERE id = ?", if (value) 1 else 0, id)
    fun trash(id: Long, value: Boolean) = run("UPDATE notes SET trashed = ? WHERE id = ?", if (value) 1 else 0, id)
    fun setFolder(id: Long, folder: String) = run("UPDATE notes SET folder = ? WHERE id = ?", folder, id)
    fun setColor(id: Long, color: Int) = run("UPDATE notes SET color = ? WHERE id = ?", color, id)

    fun deleteForever(id: Long) {
        run("DELETE FROM boxes WHERE note = ? OR tnote = ?", id, id)
        run("DELETE FROM pages WHERE note = ?", id)
        run("DELETE FROM notes WHERE id = ?", id)
        run("VACUUM")
    }

    fun boxes(page: Long): List<LinkBox> =
        readableDatabase.rawQuery("SELECT id, x, anchor, dy, tnote, tpage, word, idx FROM boxes WHERE page = ?", arrayOf("$page")).use { c ->
            buildList {
                while (c.moveToNext()) add(
                    LinkBox(c.getLong(0), c.getFloat(1), c.getInt(2), c.getFloat(3),
                        c.getLong(4), c.getLong(5), c.getString(6), c.getInt(7))
                )
            }
        }

    fun boxCount(note: Long) = number("SELECT COUNT(*) FROM boxes WHERE note = ?", note)

    fun addBox(note: Long, page: Long, tnote: Long, tpage: Long, word: String, idx: Int, anchor: Int) = run(
        "INSERT INTO boxes(note, page, x, y, tnote, tpage, word, idx, anchor) VALUES(?, ?, 0.5, 0, ?, ?, ?, ?, ?)",
        note, page, tnote, tpage, word, idx, anchor
    )

    fun moveBox(b: LinkBox) = run("UPDATE boxes SET x = ?, anchor = ?, dy = ? WHERE id = ?", b.x, b.anchor, b.dy, b.id)

    fun deleteBox(id: Long) {
        run("DELETE FROM boxes WHERE id = ?", id)
        run("VACUUM")
    }
}
