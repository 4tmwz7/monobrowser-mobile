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
        db.execSQL("CREATE INDEX history_url ON history (url)")
        db.execSQL("CREATE INDEX history_visited_url ON history (visited_at, url)")
        createUrlSummaryTable(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("CREATE INDEX IF NOT EXISTS history_visited_url ON history (visited_at, url)")
        }
        if (oldVersion < 3) {
            createUrlSummaryTable(db)
            rebuildUrlSummary(db)
        }
        // Covered by history_visited_url; it only made every visit write one more index.
        if (oldVersion < 4) db.execSQL("DROP INDEX IF EXISTS history_visited")
    }

    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Safe recovery if a newer schema is downgraded back to this build: rebuild history_urls when `history` is
        // compatible, otherwise drop and recreate instead of failing with SQLiteException.
        db.execSQL("DROP TABLE IF EXISTS history_urls")
        runCatching {
            db.execSQL("CREATE INDEX IF NOT EXISTS history_url ON history (url)")
            db.execSQL("CREATE INDEX IF NOT EXISTS history_visited_url ON history (visited_at, url)")
            createUrlSummaryTable(db)
            rebuildUrlSummary(db)
        }.onFailure {
            db.execSQL("DROP TABLE IF EXISTS history_urls")
            db.execSQL("DROP TABLE IF EXISTS history")
            onCreate(db)
        }
    }

    /**
     * One summary row per distinct URL (visit count, latest title, latest visit id/timestamp).
     * Lets [suggest] and [recent] walk pre-sorted indexes with zero GROUP BY / temp sort on up to 10k visit rows.
     */
    private fun createUrlSummaryTable(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS history_urls (" +
                "url TEXT PRIMARY KEY NOT NULL, " +
                "title TEXT NOT NULL DEFAULT '', " +
                "visit_count INTEGER NOT NULL DEFAULT 1, " +
                "last_id INTEGER NOT NULL, " +
                "last_visited INTEGER NOT NULL)",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS history_urls_rank ON history_urls (visit_count DESC, last_visited DESC)")
        db.execSQL("CREATE INDEX IF NOT EXISTS history_urls_visited ON history_urls (last_visited DESC, last_id DESC)")
    }

    private fun rebuildUrlSummary(db: SQLiteDatabase) {
        db.delete("history_urls", null, null)
        db.execSQL(
            "INSERT INTO history_urls (url, title, visit_count, last_id, last_visited) " +
                "SELECT g.url, " +
                "COALESCE((SELECT h2.title FROM history h2 WHERE h2.url = g.url AND h2.title != '' ORDER BY h2._id DESC LIMIT 1), ''), " +
                "g.c, g.max_id, g.max_t " +
                "FROM (SELECT url, COUNT(*) AS c, MAX(_id) AS max_id, MAX(visited_at) AS max_t FROM history GROUP BY url) g",
        )
    }

    private fun refreshUrlSummary(db: SQLiteDatabase, url: String) {
        db.rawQuery(
            "SELECT COUNT(*), MAX(_id), MAX(visited_at), " +
                "COALESCE((SELECT h2.title FROM history h2 WHERE h2.url = ? AND h2.title != '' ORDER BY h2._id DESC LIMIT 1), '') " +
                "FROM history WHERE url = ?",
            arrayOf(url, url),
        ).use { c ->
            if (c.moveToFirst() && c.getInt(0) > 0) {
                val values = ContentValues().apply {
                    put("url", url)
                    put("title", c.getString(3).orEmpty())
                    put("visit_count", c.getInt(0))
                    put("last_id", c.getLong(1))
                    put("last_visited", c.getLong(2))
                }
                db.insertWithOnConflict("history_urls", null, values, SQLiteDatabase.CONFLICT_REPLACE)
            } else {
                db.delete("history_urls", "url = ?", arrayOf(url))
            }
        }
    }

    /** Updates or inserts [url] in `history_urls` (standard SQLite 3.19+ compatible without ON CONFLICT DO UPDATE). */
    private fun upsertUrlVisit(db: SQLiteDatabase, url: String, title: String, rowId: Long, now: Long) {
        val updated = if (title.isNotEmpty()) {
            db.compileStatement(
                "UPDATE history_urls SET title = ?, visit_count = visit_count + 1, " +
                    "last_id = CASE WHEN ? > last_id THEN ? ELSE last_id END, " +
                    "last_visited = CASE WHEN ? > last_visited THEN ? ELSE last_visited END WHERE url = ?",
            ).use { st ->
                st.bindString(1, title)
                st.bindLong(2, rowId)
                st.bindLong(3, rowId)
                st.bindLong(4, now)
                st.bindLong(5, now)
                st.bindString(6, url)
                st.executeUpdateDelete()
            }
        } else {
            db.compileStatement(
                "UPDATE history_urls SET visit_count = visit_count + 1, " +
                    "last_id = CASE WHEN ? > last_id THEN ? ELSE last_id END, " +
                    "last_visited = CASE WHEN ? > last_visited THEN ? ELSE last_visited END WHERE url = ?",
            ).use { st ->
                st.bindLong(1, rowId)
                st.bindLong(2, rowId)
                st.bindLong(3, now)
                st.bindLong(4, now)
                st.bindString(5, url)
                st.executeUpdateDelete()
            }
        }
        if (updated == 0) {
            db.insert("history_urls", null, ContentValues().apply {
                put("url", url)
                put("title", title)
                put("visit_count", 1)
                put("last_id", rowId)
                put("last_visited", now)
            })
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
                    if (title.isNotEmpty()) {
                        db.execSQL(
                            "UPDATE history_urls SET title = ?, last_visited = CASE WHEN ? > last_visited THEN ? ELSE last_visited END WHERE url = ?",
                            arrayOf<Any>(title, now, now, url),
                        )
                    } else {
                        db.execSQL(
                            "UPDATE history_urls SET last_visited = CASE WHEN ? > last_visited THEN ? ELSE last_visited END WHERE url = ?",
                            arrayOf<Any>(now, now, url),
                        )
                    }
                    db.setTransactionSuccessful()
                    return
                }
            }
            val rowId = db.insert("history", null, ContentValues().apply { put("url", url); put("title", title); put("visited_at", now) })
            if (rowId >= 0L) upsertUrlVisit(db, url, title, rowId, now)
            // Trim periodically instead of running a DELETE subquery on every single navigation.
            if (rowId > MAX_ROWS && rowId % PRUNE_EVERY == 0L) {
                val cutoff = (rowId - MAX_ROWS).toString()
                val prunedUrls = ArrayList<String>()
                db.rawQuery("SELECT DISTINCT url FROM history WHERE _id <= ?", arrayOf(cutoff)).use { c ->
                    while (c.moveToNext()) prunedUrls.add(c.getString(0))
                }
                db.execSQL("DELETE FROM history WHERE _id <= ?", arrayOf(cutoff))
                for (pruned in prunedUrls) refreshUrlSummary(db, pruned)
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
            db.execSQL("DELETE FROM history WHERE _id NOT IN (SELECT _id FROM history ORDER BY visited_at DESC, _id DESC LIMIT $MAX_ROWS)")
            rebuildUrlSummary(db)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** The title often arrives after the page finished; attach it to the newest visit of that URL. */
    fun updateTitle(url: String, title: String) {
        if (title.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.execSQL(
                "UPDATE history SET title = ? WHERE _id = (SELECT MAX(_id) FROM history WHERE url = ?)",
                arrayOf(title, url),
            )
            db.execSQL("UPDATE history_urls SET title = ? WHERE url = ?", arrayOf(title, url))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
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

    /** One entry per URL, most visited/recent first, for the address-bar dropdown (walks pre-sorted `history_urls_rank`). */
    fun suggest(query: String, limit: Int = 5): List<HistoryEntry> {
        val text = query.trim()
        if (text.isEmpty() || limit <= 0) return emptyList()
        val like = "%${escapeLike(text)}%"
        return readableDatabase.rawQuery(
            "SELECT last_id, url, title, last_visited FROM history_urls " +
                "WHERE url LIKE ? ESCAPE '\\' OR title LIKE ? ESCAPE '\\' " +
                "ORDER BY visit_count DESC, last_visited DESC LIMIT $limit",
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

    /** The most recently visited pages, one entry per URL, newest first (walks `history_urls_visited` directly). */
    fun recent(limit: Int = 5): List<HistoryEntry> {
        if (limit <= 0) return emptyList()
        return readableDatabase.rawQuery(
            "SELECT last_id, url, title, last_visited FROM history_urls " +
                "ORDER BY last_visited DESC, last_id DESC LIMIT $limit",
            null,
        ).use { c ->
            buildList { while (c.moveToNext()) add(HistoryEntry(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3))) }
        }
    }

    fun delete(id: Long) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val url = db.rawQuery("SELECT url FROM history WHERE _id = ?", arrayOf(id.toString())).use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
            db.delete("history", "_id = ?", arrayOf(id.toString()))
            if (url != null) refreshUrlSummary(db, url)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun clear() {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("history", null, null)
            db.delete("history_urls", null, null)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun escapeLike(text: String) = text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

    private companion object {
        const val DB_VERSION = 4
        const val DEDUPE_MS = 5_000L
        const val MAX_ROWS = 10_000
        const val PRUNE_EVERY = 100L
    }
}
