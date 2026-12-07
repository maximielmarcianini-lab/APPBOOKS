package com.example.pdfreader

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** A book in the recent list, with the reading progress (page is 0-based). */
data class RecentBook(
    val uri: String,
    val title: String,
    val page: Int,
    val pageCount: Int,
    val lastOpened: Long,
) {
    val percent: Int
        get() = if (pageCount <= 0) 0 else ((page + 1) * 100 / pageCount).coerceIn(0, 100)
}

/**
 * Small settings and progress store. SharedPreferences is enough here: a few flags and a
 * list of at most [MAX_RECENTS] books, written asynchronously with apply().
 */
class ReaderPrefs(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("appbooks", Context.MODE_PRIVATE)

    var nightMode: Boolean
        get() = prefs.getBoolean(KEY_NIGHT, false)
        set(value) = prefs.edit().putBoolean(KEY_NIGHT, value).apply()

    var continuousScroll: Boolean
        get() = prefs.getBoolean(KEY_CONTINUOUS, false)
        set(value) = prefs.edit().putBoolean(KEY_CONTINUOUS, value).apply()

    var orientation: Int
        get() = prefs.getInt(KEY_ORIENTATION, ORIENTATION_AUTO)
        set(value) = prefs.edit().putInt(KEY_ORIENTATION, value).apply()

    fun appNightMode(): Int =
        if (nightMode) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM

    /** Recent books, most recently read first. */
    fun recents(): List<RecentBook> {
        val raw = prefs.getString(KEY_RECENTS, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).map { i ->
                val o = array.getJSONObject(i)
                RecentBook(
                    uri = o.getString("uri"),
                    title = o.optString("title"),
                    page = o.optInt("page"),
                    pageCount = o.optInt("pageCount"),
                    lastOpened = o.optLong("lastOpened"),
                )
            }.sortedByDescending { it.lastOpened }
        } catch (e: JSONException) {
            emptyList()
        }
    }

    fun find(uri: String): RecentBook? = recents().firstOrNull { it.uri == uri }

    /** Adds or replaces a book. Returns the books dropped because the list was full. */
    fun upsert(book: RecentBook): List<RecentBook> {
        val list = recents().filterNot { it.uri == book.uri }.toMutableList()
        list.add(0, book)
        val dropped = if (list.size > MAX_RECENTS) list.subList(MAX_RECENTS, list.size).toList() else emptyList()
        save(list.take(MAX_RECENTS))
        return dropped
    }

    fun updateProgress(uri: String, page: Int, pageCount: Int) {
        val now = System.currentTimeMillis()
        save(recents().map {
            if (it.uri == uri) it.copy(page = page, pageCount = pageCount, lastOpened = now) else it
        })
    }

    fun remove(uri: String) {
        save(recents().filterNot { it.uri == uri })
    }

    private fun save(list: List<RecentBook>) {
        val array = JSONArray()
        for (book in list) {
            array.put(
                JSONObject()
                    .put("uri", book.uri)
                    .put("title", book.title)
                    .put("page", book.page)
                    .put("pageCount", book.pageCount)
                    .put("lastOpened", book.lastOpened)
            )
        }
        prefs.edit().putString(KEY_RECENTS, array.toString()).apply()
    }

    companion object {
        const val ORIENTATION_AUTO = 0
        const val ORIENTATION_PORTRAIT = 1
        const val ORIENTATION_LANDSCAPE = 2

        private const val MAX_RECENTS = 30
        private const val KEY_NIGHT = "night_mode"
        private const val KEY_CONTINUOUS = "continuous_scroll"
        private const val KEY_ORIENTATION = "orientation"
        private const val KEY_RECENTS = "recents"
    }
}
