package za.co.moneycoach.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class Db(ctx: Context) : SQLiteOpenHelper(ctx, "moneycoach.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE txns(id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER NOT NULL, date TEXT NOT NULL,
               amount REAL NOT NULL, account TEXT NOT NULL DEFAULT '', merchant TEXT NOT NULL DEFAULT '',
               kind TEXT NOT NULL DEFAULT 'other', balance REAL, category TEXT NOT NULL DEFAULT 'other',
               source TEXT NOT NULL DEFAULT 'email', raw TEXT NOT NULL DEFAULT '', ukey TEXT NOT NULL UNIQUE,
               note TEXT NOT NULL DEFAULT '')"""
        )
        db.execSQL("CREATE INDEX txns_ts ON txns(ts)")
        db.execSQL("CREATE TABLE rules(pattern TEXT PRIMARY KEY, category TEXT NOT NULL)")
        db.execSQL("CREATE TABLE seen(ukey TEXT PRIMARY KEY, ts INTEGER NOT NULL, text TEXT NOT NULL DEFAULT '', parsed INTEGER NOT NULL DEFAULT 1)")
        db.execSQL(
            """CREATE TABLE cards(id INTEGER PRIMARY KEY AUTOINCREMENT, tab TEXT NOT NULL, title TEXT NOT NULL,
               json TEXT NOT NULL, status TEXT NOT NULL DEFAULT 'new', created_at INTEGER NOT NULL, day TEXT NOT NULL DEFAULT '')"""
        )
        db.execSQL("CREATE TABLE points(ts INTEGER PRIMARY KEY, lat REAL NOT NULL, lng REAL NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}
}

object Store {
    private lateinit var db: Db
    fun init(ctx: Context) { if (!::db.isInitialized) db = Db(ctx.applicationContext) }
    private val w get() = db.writableDatabase
    private val r get() = db.readableDatabase

    // ---------- transactions ----------
    fun insertTxn(t: Txn): Boolean {
        val v = ContentValues().apply {
            put("ts", t.ts); put("date", t.date); put("amount", t.amount); put("account", t.account)
            put("merchant", t.merchant); put("kind", t.kind)
            if (t.balance != null) put("balance", t.balance) else putNull("balance")
            put("category", t.category); put("source", t.source); put("raw", t.raw); put("ukey", t.key); put("note", t.note)
        }
        return w.insertWithOnConflict("txns", null, v, SQLiteDatabase.CONFLICT_IGNORE) != -1L
    }

    fun txnsBetween(fromTs: Long, toTs: Long): List<Txn> =
        r.rawQuery("SELECT * FROM txns WHERE ts>=? AND ts<? ORDER BY ts", arrayOf(fromTs.toString(), toTs.toString())).use { c -> readTxns(c) }

    fun allTxns(): List<Txn> = r.rawQuery("SELECT * FROM txns ORDER BY ts", null).use { c -> readTxns(c) }

    fun hasTxns(): Boolean = r.rawQuery("SELECT 1 FROM txns LIMIT 1", null).use { it.moveToFirst() }

    fun setCategory(id: Long, cat: String) {
        w.update("txns", ContentValues().apply { put("category", cat) }, "id=?", arrayOf(id.toString()))
    }

    /** An email alert for the same amount on the same account within a few days (so an import doesn't count it twice). */
    fun hasSimilarAlert(amount: Double, account: String, fromTs: Long, toTs: Long): Boolean =
        r.rawQuery("SELECT 1 FROM txns WHERE source IN ('email','ai') AND ABS(amount-?)<0.005 AND (account=? OR account='') AND ts>=? AND ts<? LIMIT 1",
            arrayOf(amount.toString(), account, fromTs.toString(), toTs.toString())).use { it.moveToFirst() }

    fun fix(id: Long, merchant: String, cat: String) {
        w.update("txns", ContentValues().apply { put("merchant", merchant); put("category", cat) }, "id=?", arrayOf(id.toString()))
    }

    /** How many rows of this amount, on this account, from these sources, in the time window. */
    fun countSimilar(amount: Double, account: String, fromTs: Long, toTs: Long, sources: String): Int =
        r.rawQuery("SELECT COUNT(*) FROM txns WHERE source IN ($sources) AND ABS(amount-?)<0.005 AND (account=? OR account='') AND ts>=? AND ts<?",
            arrayOf(amount.toString(), account, fromTs.toString(), toTs.toString())).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    /** A statement row for the same amount on the same account within a few days. */
    fun hasSimilarImport(amount: Double, account: String, fromTs: Long, toTs: Long): Boolean =
        r.rawQuery("SELECT 1 FROM txns WHERE source='import' AND ABS(amount-?)<0.005 AND (account=? OR account='') AND ts>=? AND ts<? LIMIT 1",
            arrayOf(amount.toString(), account, fromTs.toString(), toTs.toString())).use { it.moveToFirst() }

    fun importsLike(amount: Double, account: String, fromTs: Long, toTs: Long): List<Txn> =
        r.rawQuery("SELECT * FROM txns WHERE source='import' AND ABS(amount-?)<0.005 AND account=? AND ts>=? AND ts<? ORDER BY ts",
            arrayOf(amount.toString(), account, fromTs.toString(), toTs.toString())).use { c -> readTxns(c) }

    fun countSameRow(amount: Double, account: String, date: String, raw: String): Int =
        r.rawQuery("SELECT COUNT(*) FROM txns WHERE source='import' AND ABS(amount-?)<0.005 AND account=? AND date=? AND raw=?",
            arrayOf(amount.toString(), account, date, raw)).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    fun redate(amount: Double, balance: Double, account: String, date: String, ts: Long) {
        w.update("txns", ContentValues().apply { put("date", date); put("ts", ts) },
            "source='import' AND ABS(amount-?)<0.005 AND ABS(balance-?)<0.005 AND account=? AND date<>?",
            arrayOf(amount.toString(), balance.toString(), account, date))
    }

    fun fixTs(id: Long, ts: Long) { w.update("txns", ContentValues().apply { put("ts", ts) }, "id=?", arrayOf(id.toString())) }

    fun countImportRow(amount: Double, balance: Double, account: String): Int =
        r.rawQuery("SELECT COUNT(*) FROM txns WHERE source='import' AND ABS(amount-?)<0.005 AND ABS(balance-?)<0.005 AND account=?",
            arrayOf(amount.toString(), balance.toString(), account)).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    fun setCategoryNote(id: Long, cat: String, note: String) {
        w.update("txns", ContentValues().apply { put("category", cat); put("note", note.take(300)) }, "id=?", arrayOf(id.toString()))
    }

    fun txnByKey(key: String): Txn? = r.rawQuery("SELECT * FROM txns WHERE ukey=?", arrayOf(key)).use { c -> readTxns(c).firstOrNull() }

    fun recategorizeMerchant(merchant: String, cat: String) {
        w.update("txns", ContentValues().apply { put("category", cat) }, "merchant=?", arrayOf(merchant))
    }

    fun deleteTxn(id: Long) { w.delete("txns", "id=?", arrayOf(id.toString())) }

    private fun readTxns(c: Cursor): List<Txn> {
        val out = ArrayList<Txn>()
        while (c.moveToNext()) {
            val bi = c.getColumnIndexOrThrow("balance")
            out += Txn(
                id = c.getLong(c.getColumnIndexOrThrow("id")),
                ts = c.getLong(c.getColumnIndexOrThrow("ts")),
                date = c.getString(c.getColumnIndexOrThrow("date")),
                amount = c.getDouble(c.getColumnIndexOrThrow("amount")),
                account = c.getString(c.getColumnIndexOrThrow("account")),
                merchant = c.getString(c.getColumnIndexOrThrow("merchant")),
                kind = c.getString(c.getColumnIndexOrThrow("kind")),
                balance = if (c.isNull(bi)) null else c.getDouble(bi),
                category = c.getString(c.getColumnIndexOrThrow("category")),
                source = c.getString(c.getColumnIndexOrThrow("source")),
                raw = c.getString(c.getColumnIndexOrThrow("raw")),
                key = c.getString(c.getColumnIndexOrThrow("ukey")),
                note = c.getString(c.getColumnIndexOrThrow("note")),
            )
        }
        return out
    }

    // ---------- merchant rules learned from you ----------
    fun removeRule(pattern: String) { w.delete("rules", "pattern=?", arrayOf(pattern.uppercase())) }

    /** Longest pattern first, so a full name beats a surname. */
    fun rules(): List<Pair<String, String>> =
        r.rawQuery("SELECT pattern, category FROM rules ORDER BY LENGTH(pattern) DESC", null).use { c ->
            val out = ArrayList<Pair<String, String>>()
            while (c.moveToNext()) out += c.getString(0) to c.getString(1)
            out
        }

    fun putRule(pattern: String, cat: String) {
        w.insertWithOnConflict("rules", null, ContentValues().apply { put("pattern", pattern.uppercase()); put("category", cat) }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    // ---------- emails already handled ----------
    /** Emails that couldn't be read are tried again on the next sync. */
    fun seen(key: String): Boolean = r.rawQuery("SELECT 1 FROM seen WHERE ukey=? AND parsed=1", arrayOf(key)).use { it.moveToFirst() }

    fun oldestUnread(): Long? = r.rawQuery("SELECT MIN(ts) FROM seen WHERE parsed=0", null).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }

    fun countBySource(src: String): Int = r.rawQuery("SELECT COUNT(*) FROM txns WHERE source=?", arrayOf(src)).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    fun markSeen(key: String, ts: Long, text: String, parsed: Boolean) {
        w.insertWithOnConflict("seen", null, ContentValues().apply {
            put("ukey", key); put("ts", ts); put("text", if (parsed) "" else text.take(2000)); put("parsed", if (parsed) 1 else 0)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun unread(): List<Unread> = r.rawQuery("SELECT ukey, ts, text FROM seen WHERE parsed=0 ORDER BY ts DESC LIMIT 50", null).use { c ->
        val out = ArrayList<Unread>()
        while (c.moveToNext()) out += Unread(c.getString(0), c.getLong(1), c.getString(2))
        out
    }

    fun dismissUnread(key: String) {
        w.update("seen", ContentValues().apply { put("parsed", 1); put("text", "") }, "ukey=?", arrayOf(key))
    }

    // ---------- idea cards ----------
    fun addCard(c: Card): Long = w.insert("cards", null, ContentValues().apply {
        put("tab", c.tab); put("title", c.title); put("json", c.json); put("status", c.status)
        put("created_at", c.createdAt); put("day", c.day)
    })

    fun cards(tab: String): List<Card> =
        r.rawQuery("SELECT * FROM cards WHERE tab=? ORDER BY created_at DESC, id DESC", arrayOf(tab)).use { c ->
            val out = ArrayList<Card>()
            while (c.moveToNext()) out += Card(
                id = c.getLong(c.getColumnIndexOrThrow("id")),
                tab = c.getString(c.getColumnIndexOrThrow("tab")),
                title = c.getString(c.getColumnIndexOrThrow("title")),
                json = c.getString(c.getColumnIndexOrThrow("json")),
                status = c.getString(c.getColumnIndexOrThrow("status")),
                createdAt = c.getLong(c.getColumnIndexOrThrow("created_at")),
                day = c.getString(c.getColumnIndexOrThrow("day")),
            )
            out
        }

    fun setCardStatus(id: Long, status: String) {
        w.update("cards", ContentValues().apply { put("status", status) }, "id=?", arrayOf(id.toString()))
    }

    fun replaceCard(id: Long, title: String, json: String) {
        w.update("cards", ContentValues().apply { put("title", title); put("json", json); put("status", "new") }, "id=?", arrayOf(id.toString()))
    }

    fun clearWeek(fromDay: String) { w.delete("cards", "tab='week' AND day>=?", arrayOf(fromDay)) }

    fun deleteCards(tab: String, status: String) { w.delete("cards", "tab=? AND status=?", arrayOf(tab, status)) }
    fun deleteCards(tab: String, status: String, day: String) { w.delete("cards", "tab=? AND status=? AND day=?", arrayOf(tab, status, day)) }

    // ---------- movement ----------
    fun addPoint(p: Point) {
        w.insertWithOnConflict("points", null, ContentValues().apply { put("ts", p.ts); put("lat", p.lat); put("lng", p.lng) }, SQLiteDatabase.CONFLICT_IGNORE)
        w.delete("points", "ts<?", arrayOf((System.currentTimeMillis() - 60L * 86_400_000L).toString()))
    }

    fun points(sinceTs: Long): List<Point> =
        r.rawQuery("SELECT ts, lat, lng FROM points WHERE ts>=? ORDER BY ts", arrayOf(sinceTs.toString())).use { c ->
            val out = ArrayList<Point>()
            while (c.moveToNext()) out += Point(c.getLong(0), c.getDouble(1), c.getDouble(2))
            out
        }

    fun lastPoint(): Point? = r.rawQuery("SELECT ts, lat, lng FROM points ORDER BY ts DESC LIMIT 1", null).use { c ->
        if (c.moveToFirst()) Point(c.getLong(0), c.getDouble(1), c.getDouble(2)) else null
    }
}
