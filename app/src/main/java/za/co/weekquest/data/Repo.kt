package za.co.weekquest.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/** Single access point for all stored data. Every write bumps [changes] so screens refresh instantly. */
object Repo {
    private lateinit var helper: Db
    private lateinit var appCtx: Context
    val db: SQLiteDatabase get() = helper.writableDatabase

    private val _changes = MutableStateFlow(0)
    val changes: StateFlow<Int> = _changes
    fun bump() { _changes.value = _changes.value + 1 }

    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
        helper = Db(appCtx)
    }

    fun close() { helper.close() }
    fun reopen() { helper = Db(appCtx); bump() }
    fun dbFile(): File = appCtx.getDatabasePath(Db.NAME)
    fun photosDir(): File = File(appCtx.filesDir, "photos").apply { mkdirs() }

    // ---------- categories ----------
    fun categories(): List<Category> = db.rawQuery("SELECT * FROM categories ORDER BY builtin DESC, id", null).use { c ->
        c.list { Category(long("id"), strOrNull("key"), str("name"), str("emoji"), long("color"), int("builtin") == 1) }
    }

    fun categoryMap(): Map<Long, Category> = categories().associateBy { it.id }

    fun addCategory(name: String, emoji: String, color: Long): Long {
        val id = db.insert("categories", null, ContentValues().apply {
            put("name", name.trim()); put("emoji", emoji.ifBlank { "⭐" }); put("color", color); put("builtin", 0)
        })
        bump(); return id
    }

    fun deleteCategory(id: Long) {
        val other = db.rawQuery("SELECT id FROM categories WHERE key='other'", null).use { if (it.moveToFirst()) it.getLong(0) else 0L }
        db.execSQL("UPDATE goals SET category_id=? WHERE category_id=?", arrayOf<Any>(other, id))
        db.delete("categories", "id=? AND builtin=0", arrayOf(id.toString()))
        bump()
    }

    // ---------- goals ----------
    private fun Cursor.goal() = Goal(
        id = long("id"), weekStart = str("week_start"), originWeek = str("origin_week"),
        title = str("title"), description = str("description"), categoryId = long("category_id"),
        deadline = longOrNull("deadline"), difficulty = int("difficulty"), priority = int("priority"),
        slot = int("slot"), notes = str("notes"), budget = doubleOrNull("budget"), location = str("location"),
        coverEmoji = str("cover_emoji"), coverUri = strOrNull("cover_uri"),
        status = runCatching { Status.valueOf(str("status")) }.getOrDefault(Status.PLANNED),
        createdAt = long("created_at"), startedAt = longOrNull("started_at"), completedAt = longOrNull("completed_at"),
        reflection = str("reflection"), enjoyment = int("enjoyment"), isNew = int("is_new") == 1,
        postponedCount = int("postponed_count"), source = str("source"), xpEarned = int("xp_earned"),
        reminderMode = int("reminder_mode"), reminderDays = int("reminder_days"), reminderMinute = int("reminder_minute"),
    )

    private const val ORDER = "ORDER BY slot, priority DESC, id"

    fun goalsForWeek(week: String): List<Goal> =
        db.rawQuery("SELECT * FROM goals WHERE week_start=? $ORDER", arrayOf(week)).use { it.list { goal() } }

    fun unfinishedBefore(week: String): List<Goal> =
        db.rawQuery("SELECT * FROM goals WHERE week_start<? AND status!='COMPLETED' ORDER BY week_start DESC, id", arrayOf(week))
            .use { it.list { goal() } }

    fun allGoals(): List<Goal> = db.rawQuery("SELECT * FROM goals ORDER BY created_at", null).use { it.list { goal() } }

    fun completedGoals(): List<Goal> =
        db.rawQuery("SELECT * FROM goals WHERE status='COMPLETED' ORDER BY completed_at DESC", null).use { it.list { goal() } }

    fun openGoals(): List<Goal> =
        db.rawQuery("SELECT * FROM goals WHERE status!='COMPLETED'", null).use { it.list { goal() } }

    fun goal(id: Long): Goal? =
        db.rawQuery("SELECT * FROM goals WHERE id=?", arrayOf(id.toString())).use { if (it.moveToFirst()) it.goal() else null }

    fun saveGoal(g: Goal): Long {
        val v = ContentValues().apply {
            put("week_start", g.weekStart); put("origin_week", g.originWeek); put("title", g.title.trim())
            put("description", g.description); put("category_id", g.categoryId); put("deadline", g.deadline)
            put("difficulty", g.difficulty); put("priority", g.priority); put("slot", g.slot); put("notes", g.notes)
            put("budget", g.budget); put("location", g.location.trim()); put("cover_emoji", g.coverEmoji)
            put("cover_uri", g.coverUri); put("status", g.status.name); put("created_at", g.createdAt)
            put("started_at", g.startedAt); put("completed_at", g.completedAt); put("reflection", g.reflection)
            put("enjoyment", g.enjoyment); put("is_new", if (g.isNew) 1 else 0); put("postponed_count", g.postponedCount)
            put("source", g.source); put("xp_earned", g.xpEarned); put("reminder_mode", g.reminderMode)
            put("reminder_days", g.reminderDays); put("reminder_minute", g.reminderMinute)
        }
        val id = if (g.id == 0L) {
            ensureWeek(g.weekStart)
            db.insert("goals", null, v)
        } else {
            db.update("goals", v, "id=?", arrayOf(g.id.toString())); g.id
        }
        bump(); return id
    }

    fun deleteGoal(id: Long) {
        photos(id).forEach { File(it.path).delete() }
        db.delete("photos", "goal_id=?", arrayOf(id.toString()))
        db.delete("goals", "id=?", arrayOf(id.toString()))
        // XP already earned stays in the ledger: accumulated XP is never removed.
        bump()
    }

    fun moveGoal(id: Long, toWeek: String) {
        ensureWeek(toWeek)
        db.execSQL("UPDATE goals SET week_start=?, postponed_count=postponed_count+1 WHERE id=?", arrayOf<Any>(toWeek, id))
        bump()
    }

    private fun ensureWeek(week: String) {
        db.execSQL("INSERT OR IGNORE INTO weeks(week_start, planned_at, bonus_awarded) VALUES(?,?,0)",
            arrayOf<Any>(week, System.currentTimeMillis()))
    }

    fun weekBonusAwarded(week: String): Boolean =
        db.rawQuery("SELECT bonus_awarded FROM weeks WHERE week_start=?", arrayOf(week)).use { it.moveToFirst() && it.getInt(0) == 1 }

    fun markWeekBonus(week: String) {
        ensureWeek(week)
        db.execSQL("UPDATE weeks SET bonus_awarded=1 WHERE week_start=?", arrayOf<Any>(week))
    }

    // ---------- photos ----------
    private fun Cursor.photo() = Photo(long("id"), long("goal_id"), str("kind"), str("path"), long("taken_at"), str("sync_state"))

    fun photos(goalId: Long): List<Photo> =
        db.rawQuery("SELECT * FROM photos WHERE goal_id=? ORDER BY taken_at", arrayOf(goalId.toString())).use { it.list { photo() } }

    fun allPhotos(): List<Photo> = db.rawQuery("SELECT * FROM photos ORDER BY taken_at", null).use { it.list { photo() } }

    fun addPhoto(goalId: Long, kind: String, path: String, at: Long = System.currentTimeMillis()): Long {
        if (kind != "extra") {
            // keep only the newest before/after photo; older ones become extras so nothing is lost
            db.execSQL("UPDATE photos SET kind='extra' WHERE goal_id=? AND kind=?", arrayOf<Any>(goalId, kind))
        }
        val id = db.insert("photos", null, ContentValues().apply {
            put("goal_id", goalId); put("kind", kind); put("path", path); put("taken_at", at); put("sync_state", "local")
        })
        bump(); return id
    }

    fun deletePhoto(p: Photo) {
        File(p.path).delete()
        db.delete("photos", "id=?", arrayOf(p.id.toString()))
        bump()
    }

    // ---------- XP ----------
    fun addXp(amount: Int, reason: String, goalId: Long?, week: String?) {
        db.insert("xp_ledger", null, ContentValues().apply {
            put("at", System.currentTimeMillis()); put("amount", amount); put("reason", reason)
            put("goal_id", goalId); put("week_start", week)
        })
    }

    fun xpTotal(): Int = db.rawQuery("SELECT COALESCE(SUM(amount),0) FROM xp_ledger", null).use { it.moveToFirst(); it.getInt(0) }

    fun xpLedger(): List<XpEntry> = db.rawQuery("SELECT * FROM xp_ledger ORDER BY at", null).use { c ->
        c.list { XpEntry(long("at"), int("amount"), str("reason"), longOrNull("goal_id")) }
    }

    // ---------- achievements ----------
    fun unlocked(): Map<String, Pair<Long, Long?>> = db.rawQuery("SELECT * FROM achievements", null).use { c ->
        c.list { str("code") to (long("unlocked_at") to longOrNull("goal_id")) }.toMap()
    }

    fun unlock(code: String, goalId: Long?) {
        db.execSQL("INSERT OR IGNORE INTO achievements(code, unlocked_at, goal_id) VALUES(?,?,?)",
            arrayOf<Any?>(code, System.currentTimeMillis(), goalId))
    }

    // ---------- journal ----------
    fun journal(): List<JournalEntry> = db.rawQuery("SELECT * FROM journal ORDER BY at DESC", null).use { c ->
        c.list { JournalEntry(long("id"), long("at"), str("title"), str("body"), int("mood")) }
    }

    fun saveJournal(e: JournalEntry): Long {
        val v = ContentValues().apply { put("at", e.at); put("title", e.title); put("body", e.body); put("mood", e.mood) }
        val id = if (e.id == 0L) db.insert("journal", null, v) else { db.update("journal", v, "id=?", arrayOf(e.id.toString())); e.id }
        bump(); return id
    }

    fun deleteJournal(id: Long) { db.delete("journal", "id=?", arrayOf(id.toString())); bump() }

    // ---------- meta ----------
    fun meta(key: String): String? =
        db.rawQuery("SELECT value FROM meta WHERE key=?", arrayOf(key)).use { if (it.moveToFirst()) it.getString(0) else null }

    fun setMeta(key: String, value: String?) {
        if (value == null) db.delete("meta", "key=?", arrayOf(key))
        else db.execSQL("INSERT OR REPLACE INTO meta(key, value) VALUES(?,?)", arrayOf<Any>(key, value))
        bump()
    }
}

// ---------- cursor helpers ----------
private inline fun <T> Cursor.list(f: Cursor.() -> T): List<T> {
    val out = ArrayList<T>(count)
    while (moveToNext()) out.add(f())
    return out
}
private fun Cursor.idx(n: String) = getColumnIndexOrThrow(n)
private fun Cursor.str(n: String): String = getString(idx(n)) ?: ""
private fun Cursor.strOrNull(n: String): String? = idx(n).let { if (isNull(it)) null else getString(it) }
private fun Cursor.long(n: String): Long = getLong(idx(n))
private fun Cursor.longOrNull(n: String): Long? = idx(n).let { if (isNull(it)) null else getLong(it) }
private fun Cursor.int(n: String): Int = getInt(idx(n))
private fun Cursor.doubleOrNull(n: String): Double? = idx(n).let { if (isNull(it)) null else getDouble(it) }
