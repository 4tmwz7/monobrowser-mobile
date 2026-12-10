package com.voluene.monobrowser.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * Browsing history in plain SQLite (no Room: it would pull KSP into the build for one table).
 * Methods block on disk IO; call them off the main thread. Private tabs never reach this class.
 */
class HistoryDb(context: Context) : SQLiteOpenHelper(context.applicationContext, "history.db", null, DB_VERSION) {
    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        // WAL avoids full journal fsyncs per write and lets palette/start-page reads run concurrently with visits.
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE history (_id INTEGER PRIMARY KEY AUTOINCREMENT, url TEXT NOT NULL, " +
                "title TEXT NOT NULL DEFAULT '', visited_at INTEGER NOT NULL)",
        )
        db.execSQL("CREATE INDEX history_visited ON history (visited_at)")
        db.execSQL("CREATE INDEX history_url ON history (url)")
        db.execSQL("CREATE INDEX history_visited_url ON history (visited_at, url)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("CREATE INDEX IF NOT EXISTS history_visited_url ON history (visited_at, url)")
        }
    }

    /** Adds a visit; a repeat of the newest URL within [DEDUPE_MS] (reloads, redirects) only refreshes its row. */
    fun recordVisit(url: String, title: String, now: Long = System.currentTimeMillis()) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.rawQuery("SELECT _id, url, visited_at FROM history ORDER BY _id DESC LIMIT 1", null).use { c ->
                if (c.moveToFirst() && c.getString(1) == url && now - c.getLong(2) < DEDUPE_MS) {
                    val values = ContentValues().apply { put("visited_at", now); if (title.isNotEmpty()) put("title", title) }
                    db.update("history", values, "_id = ?", arrayOf(c.getLong(0).toString()))
                    db.setTransactionSuccessful()
                    return
                }
            }
            val rowId = db.insert("history", null, ContentValues().apply { put("url", url); put("title", title); put("visited_at", now) })
            // Trim periodically instead of running a DELETE subquery on every single navigation.
            if (rowId > MAX_ROWS && rowId % PRUNE_EVERY == 0L) {
                db.execSQL("DELETE FROM history WHERE _id <= ? - $MAX_ROWS", arrayOf(rowId.toString()))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Backup restore: inserts visits with their own times, in one transaction (no dedupe; see BackupCodec.newVisits). */
    fun insertVisits(visits: List<Triple<String, String, Long>>) {
        if (visits.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            visits.forEach { (url, title, at) ->
                db.insert("history", null, ContentValues().apply { put("url", url); put("title", title); put("visited_at", at) })
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        db.execSQL("DELETE FROM history WHERE _id NOT IN (SELECT _id FROM history ORDER BY visited_at DESC, _id DESC LIMIT $MAX_ROWS)")
    }

    /** The title often arrives after the page finished; attach it to the newest visit of that URL. */
    fun updateTitle(url: String, title: String) {
        if (title.isEmpty()) return
        writableDatabase.execSQL(
            "UPDATE history SET title = ? WHERE _id = (SELECT MAX(_id) FROM history WHERE url = ?)",
            arrayOf(title, url),
        )
    }

    /** Newest first; [query] filters by URL or title (case-insensitive substring). */
    fun search(query: String = "", limit: Int = 500): List<HistoryEntry> {
        val like = "%${escapeLike(query.trim())}%"
        val sql = if (query.isBlank()) {
            "SELECT _id, url, title, visited_at FROM history ORDER BY visited_at DESC, _id DESC LIMIT $limit"
        } else {
            "SELECT _id, url, title, visited_at FROM history WHERE url LIKE ? ESCAPE '\\' OR title LIKE ? ESCAPE '\\' " +
                "ORDER BY visited_at DESC, _id DESC LIMIT $limit"
        }
        val args = if (query.isBlank()) null else arrayOf(like, like)
        return readableDatabase.rawQuery(sql, args).use { c ->
            buildList { while (c.moveToNext()) add(HistoryEntry(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3))) }
        }
    }

    /** One entry per URL, most visited/recent first, for the address-bar dropdown. */
    fun suggest(query: String, limit: Int = 5): List<HistoryEntry> {
        val text = query.trim()
        if (text.isEmpty()) return emptyList()
        val like = "%${escapeLike(text)}%"
        return readableDatabase.rawQuery(
            "SELECT MAX(_id), url, title, MAX(visited_at) AS t FROM history " +
                "WHERE url LIKE ? ESCAPE '\\' OR title LIKE ? ESCAPE '\\' " +
                "GROUP BY url ORDER BY COUNT(*) DESC, t DESC LIMIT $limit",
            arrayOf(like, like),
        ).use { c ->
            buildList { while (c.moveToNext()) add(HistoryEntry(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3))) }
        }
    }

    /** Visit counts per URL since [since] (newest visits first when counts tie), for the start page's top sites. */
    fun mostVisited(since: Long, limit: Int = 200): List<VisitCount> =
        // Aggregate and apply LIMIT first using the covering (visited_at, url) index so the title lookup runs at most `limit` times.
        readableDatabase.rawQuery(
            "SELECT g.url, (SELECT h2.title FROM history h2 WHERE h2.url = g.url AND h2.title != '' ORDER BY h2._id DESC LIMIT 1), " +
                "g.c, g.t FROM (SELECT url, COUNT(*) AS c, MAX(visited_at) AS t FROM history WHERE visited_at >= ? " +
                "GROUP BY url ORDER BY c DESC, t DESC LIMIT $limit) g",
            arrayOf(since.toString()),
        ).use { c ->
            buildList { while (c.moveToNext()) add(VisitCount(c.getString(0), c.getString(1).orEmpty(), c.getInt(2), c.getLong(3))) }
        }

    /** How many different pages were visited since [since] (the covering visited_at, url index avoids table lookups). */
    fun distinctPagesSince(since: Long): Int =
        readableDatabase.rawQuery("SELECT COUNT(DISTINCT url) FROM history WHERE visited_at >= ?", arrayOf(since.toString())).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }

    /** The most recently visited pages, one entry per URL, newest first. */
    fun recent(limit: Int = 5): List<HistoryEntry> {
        if (limit <= 0) return emptyList()
        // Fast path: scan only the newest rows via the visited_at index and deduplicate by URL in memory.
        val window = (limit * 16).coerceAtLeast(64)
        val fast = ArrayList<HistoryEntry>(limit)
        val seen = HashSet<String>(limit * 2)
        var rowsRead = 0
        readableDatabase.rawQuery(
            "SELECT _id, url, title, visited_at FROM history ORDER BY visited_at DESC, _id DESC LIMIT $window",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                rowsRead++
                val url = c.getString(1)
                if (seen.add(url)) {
                    fast.add(HistoryEntry(c.getLong(0), url, c.getString(2), c.getLong(3)))
                    if (fast.size >= limit) return fast
                }
            }
        }
        if (rowsRead < window) return fast
        // Fallback when the newest `window` rows all belonged to fewer than `limit` distinct URLs.
        return readableDatabase.rawQuery(
            "SELECT MAX(_id), url, title, MAX(visited_at) AS t FROM history GROUP BY url ORDER BY t DESC LIMIT $limit",
            null,
        ).use { c ->
            buildList { while (c.moveToNext()) add(HistoryEntry(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3))) }
        }
    }

    fun delete(id: Long) {
        writableDatabase.delete("history", "_id = ?", arrayOf(id.toString()))
    }

    fun clear() {
        writableDatabase.delete("history", null, null)
    }

    private fun escapeLike(text: String) = text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

    private companion object {
        const val DB_VERSION = 2
        const val DEDUPE_MS = 5_000L
        const val MAX_ROWS = 10_000
        const val PRUNE_EVERY = 100L
    }
}
