package za.co.weekquest.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class Db(ctx: Context) : SQLiteOpenHelper(ctx, NAME, null, VERSION) {

    companion object {
        const val NAME = "weekquest.db"
        const val VERSION = 1

        val DEFAULT_CATEGORIES = listOf(
            Triple("adventure", "Adventures & exploration", "🧭") to 0xFF2BB673,
            Triple("cooking", "Cooking & food", "🍳") to 0xFFF29E38,
            Triple("learning", "Learning & education", "📚") to 0xFF4C8DF6,
            Triple("health", "Health & fitness", "💪") to 0xFFE5484D,
            Triple("entertainment", "Entertainment", "🎬") to 0xFFB45CF2,
            Triple("hobbies", "Hobbies", "🎣") to 0xFF19B5C8,
            Triple("personal", "Personal development", "🌱") to 0xFF7BC043,
            Triple("tech", "Technology & creativity", "💡") to 0xFF6C6CF2,
            Triple("social", "Social experiences", "🤝") to 0xFFF25C9A,
            Triple("building", "Shopping & building projects", "🧱") to 0xFFE0B23A,
            Triple("other", "Other", "✨") to 0xFF8E8EA8,
        )
    }

    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(false)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE categories(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                key TEXT, name TEXT NOT NULL, emoji TEXT NOT NULL, color INTEGER NOT NULL,
                builtin INTEGER NOT NULL DEFAULT 0)"""
        )
        db.execSQL(
            """CREATE TABLE weeks(
                week_start TEXT PRIMARY KEY, planned_at INTEGER, bonus_awarded INTEGER NOT NULL DEFAULT 0)"""
        )
        db.execSQL(
            """CREATE TABLE goals(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                week_start TEXT NOT NULL, origin_week TEXT NOT NULL,
                title TEXT NOT NULL, description TEXT NOT NULL DEFAULT '',
                category_id INTEGER NOT NULL, deadline INTEGER,
                difficulty INTEGER NOT NULL DEFAULT 1, priority INTEGER NOT NULL DEFAULT 1,
                slot INTEGER NOT NULL DEFAULT 0, notes TEXT NOT NULL DEFAULT '',
                budget REAL, location TEXT NOT NULL DEFAULT '',
                cover_emoji TEXT NOT NULL DEFAULT '', cover_uri TEXT,
                status TEXT NOT NULL DEFAULT 'PLANNED',
                created_at INTEGER NOT NULL, started_at INTEGER, completed_at INTEGER,
                reflection TEXT NOT NULL DEFAULT '', enjoyment INTEGER NOT NULL DEFAULT 0,
                is_new INTEGER NOT NULL DEFAULT 0, postponed_count INTEGER NOT NULL DEFAULT 0,
                source TEXT NOT NULL DEFAULT 'user', xp_earned INTEGER NOT NULL DEFAULT 0,
                reminder_mode INTEGER NOT NULL DEFAULT 0, reminder_days INTEGER NOT NULL DEFAULT 0,
                reminder_minute INTEGER NOT NULL DEFAULT 1080)"""
        )
        db.execSQL("CREATE INDEX idx_goals_week ON goals(week_start)")
        db.execSQL(
            """CREATE TABLE photos(
                id INTEGER PRIMARY KEY AUTOINCREMENT, goal_id INTEGER NOT NULL,
                kind TEXT NOT NULL, path TEXT NOT NULL, taken_at INTEGER NOT NULL,
                sync_state TEXT NOT NULL DEFAULT 'local', remote_id TEXT)"""
        )
        db.execSQL("CREATE INDEX idx_photos_goal ON photos(goal_id)")
        db.execSQL(
            """CREATE TABLE xp_ledger(
                id INTEGER PRIMARY KEY AUTOINCREMENT, at INTEGER NOT NULL, amount INTEGER NOT NULL,
                reason TEXT NOT NULL, goal_id INTEGER, week_start TEXT)"""
        )
        db.execSQL("CREATE TABLE achievements(code TEXT PRIMARY KEY, unlocked_at INTEGER NOT NULL, goal_id INTEGER)")
        db.execSQL(
            """CREATE TABLE journal(
                id INTEGER PRIMARY KEY AUTOINCREMENT, at INTEGER NOT NULL, title TEXT NOT NULL DEFAULT '',
                body TEXT NOT NULL DEFAULT '', mood INTEGER NOT NULL DEFAULT 0)"""
        )
        db.execSQL("CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT)")

        DEFAULT_CATEGORIES.forEach { (t, color) ->
            db.insert("categories", null, ContentValues().apply {
                put("key", t.first); put("name", t.second); put("emoji", t.third)
                put("color", color); put("builtin", 1)
            })
        }
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Future migrations go here, one step at a time. Never drop user data.
    }
}
