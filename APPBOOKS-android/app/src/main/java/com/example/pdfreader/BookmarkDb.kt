package com.example.pdfreader

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** A user bookmark. page is 0-based. */
data class Bookmark(val page: Int, val note: String, val createdAt: Long)

/**
 * Bookmarks in plain SQLite. Room would need an annotation processor (KSP) for a single
 * table with three queries, so SQLiteOpenHelper keeps the build simpler.
 */
class BookmarkDb(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "appbooks.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE bookmarks (" +
                "_id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "book_uri TEXT NOT NULL, " +
                "page INTEGER NOT NULL, " +
                "note TEXT NOT NULL DEFAULT '', " +
                "created_at INTEGER NOT NULL, " +
                "UNIQUE(book_uri, page) ON CONFLICT REPLACE)"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun list(bookUri: String): List<Bookmark> =
        readableDatabase.query(
            "bookmarks", arrayOf("page", "note", "created_at"),
            "book_uri = ?", arrayOf(bookUri), null, null, "page ASC"
        ).use { cursor ->
            val result = ArrayList<Bookmark>(cursor.count)
            while (cursor.moveToNext()) {
                result.add(Bookmark(cursor.getInt(0), cursor.getString(1) ?: "", cursor.getLong(2)))
            }
            result
        }

    fun add(bookUri: String, page: Int, note: String) {
        val values = ContentValues().apply {
            put("book_uri", bookUri)
            put("page", page)
            put("note", note)
            put("created_at", System.currentTimeMillis())
        }
        writableDatabase.insert("bookmarks", null, values)
    }

    fun remove(bookUri: String, page: Int) {
        writableDatabase.delete("bookmarks", "book_uri = ? AND page = ?", arrayOf(bookUri, page.toString()))
    }
}
