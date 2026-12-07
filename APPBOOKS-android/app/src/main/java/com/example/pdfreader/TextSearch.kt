package com.example.pdfreader

import java.text.Normalizer

/** A search match: 0-based page and a short piece of text around it. */
data class SearchHit(val page: Int, val snippet: String)

/** Text helpers for search (accent- and case-insensitive) and for reading aloud. */
object TextSearch {

    private val whitespace = Regex("\\s+")

    /** Lower-case and strip accents, one character for one character, so indexes match. */
    fun fold(text: String): String {
        val out = StringBuilder(text.length)
        for (c in text) {
            val base = if (c.code < 0x80) {
                c
            } else {
                Normalizer.normalize(c.toString(), Normalizer.Form.NFD).firstOrNull() ?: c
            }
            out.append(base.lowercaseChar())
        }
        return out.toString()
    }

    /** Adds the matches of [foldedQuery] in [text] to [hits], up to [limit] in total. */
    fun findIn(text: String, foldedQuery: String, page: Int, hits: MutableList<SearchHit>, limit: Int) {
        if (foldedQuery.isEmpty() || text.isEmpty()) return
        val folded = fold(text)
        var from = 0
        while (hits.size < limit) {
            val index = folded.indexOf(foldedQuery, from)
            if (index < 0) break
            val start = (index - 40).coerceAtLeast(0)
            val end = (index + foldedQuery.length + 60).coerceAtMost(text.length)
            val snippet = text.substring(start, end).replace(whitespace, " ").trim()
            hits.add(SearchHit(page, (if (start > 0) "…" else "") + snippet + (if (end < text.length) "…" else "")))
            from = index + foldedQuery.length
        }
    }

    /** Joins words split across lines and turns line breaks into spaces for TTS. */
    fun cleanForSpeech(text: String): String =
        text.replace(Regex("-\\s*\\n\\s*"), "")
            .replace(whitespace, " ")
            .trim()
}
