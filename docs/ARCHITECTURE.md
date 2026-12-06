# WeekQuest — Architecture & Decisions

*Make life interesting, one week at a time.*

## 1. Platform decision

| Decision | Choice | Why |
|---|---|---|
| Platform | Native Android (Kotlin) | Daily use is on a Samsung S22+; needs camera, reliable alarms when the app is closed, local photos. |
| UI | Jetpack Compose + Material 3, custom theme | Modern, animated, dark/light themes, no WebView. |
| Database | SQLite (Android built-in, `SQLiteOpenHelper`) | Persistent, offline, zero extra build tooling, easy to back up as one file. |
| Photos | App-private storage `files/photos/<year>/<week>/` | Private to the app (not in the gallery), survives OneDrive being off. |
| Reminders | `AlarmManager` exact alarms + boot receiver | Fires when the app is closed and after a phone restart. |
| Security | Optional fingerprint / screen-lock app lock (BiometricPrompt) | A single-user personal app on one phone; no passwords to leak. |
| Build | GitHub Actions → APK release asset | No PC needed. |

Everything runs on the phone. There is no server, so there is no account to hack and the app works with no data.

## 2. Modules

```
za.co.weekquest
├─ data/      Db (schema), Models, Repo (all reads/writes), Weeks (Sunday-week maths), Backup
├─ engine/    Xp (levels/titles), Achievements (definitions + unlock checks),
│             Stats (one snapshot computed from stored data), Game (start/complete/award flow),
│             Fun (Memory Lane, Mystery Challenge)
├─ notify/    Reminders (scheduling), ReminderReceiver, BootReceiver, Notifier
└─ ui/        MainActivity, Theme, Nav, one file per screen, Charts (Canvas), Celebration
```

Rule: screens never compute statistics themselves. They ask `Stats`, which reads the database, so every number is real and updates the moment a task changes (`Repo.changes` flow).

## 3. Database schema (v1)

```
categories   id, key, name, emoji, color, builtin
weeks        week_start (Sunday, yyyy-MM-dd) PK, planned_at, bonus_awarded
goals        id, week_start, origin_week, title, description, category_id, deadline,
             difficulty (0 easy..3 major), priority (0..2), slot (0 essential, 1 additional, 2 bonus),
             notes, budget, location, cover_emoji, cover_uri, status (PLANNED|IN_PROGRESS|COMPLETED),
             created_at, started_at, completed_at, reflection, enjoyment (1..5), is_new,
             postponed_count, source (user|mystery), xp_earned,
             reminder_mode (0 off,1 daily,2 every 2 days,3 custom days), reminder_days (bitmask), reminder_minute
photos       id, goal_id, kind (before|after|extra), path, taken_at, sync_state (local|pending|uploaded), remote_id
xp_ledger    id, at, amount, reason, goal_id, week_start        -- append-only, XP is never removed
achievements code PK, unlocked_at, goal_id
journal      id, at, title, body, mood
meta         key PK, value
```

* Weeks run **Sunday → Saturday**. Planning on Sunday fills the week that starts that day.
* Unfinished goals are never deleted. They stay in their week and show under "Carried over"; **Postpone** moves them on and counts `postponed_count`.
* Completed goals keep their photos, reflection and XP forever. History is never rewritten.

## 4. XP & levels

Base XP: Easy 50 · Normal 100 · Challenging 200 · Major 500.
Bonuses: bonus-slot goal +50 · "something completely new" +50 · whole week completed +150 ·
weekly streak +25 × streak (max +200) · every achievement has its own XP.
A goal pays XP once (reopening and re-completing does not pay twice). Missing a goal costs nothing.

Level curve (unlimited): XP needed to go from level L to L+1 = `round(75 × L^1.05)`.
At ~700 XP a week: Level 5 in the first week or two, Level 20 in ~5 months, ~Level 30 after a year, Level 50 ≈ 3 years, Level 100 ≈ 12 years — a long-haul legend.

Titles: 1 Beginner · 3 Wanderer · 5 Explorer · 10 Adventurer · 15 Pathfinder · 20 Experienced · 30 Seasoned Voyager ·
40 Trailblazer · 50 Master Explorer · 75 Grand Voyager · 100 Legendary · 150 Mythic · 200 Eternal ·
then **Ascendant I, II, III…** every 50 levels for ever.

## 5. Achievements

Defined in code (`engine/Achievements.kt`) as `code, group, title, description, emoji, xp, secret, test(stats)`.
After each completion, photo, journal entry or plan, all locked achievements are tested against a fresh `Stats` snapshot.
Secret ones appear as "???" until unlocked. New ones can be added in later versions and will unlock retroactively from history.

## 6. Photos & OneDrive

Phase 1: photos are taken with the phone camera (FileProvider → app-private file), linked to the goal by `goal_id` and `kind`, and shown as before/after. Each photo row has a `sync_state` so the UI can say *Stored on phone / Waiting to upload / On OneDrive*.

Phase 2 (OneDrive): Microsoft identity platform via **MSAL for Android** (public client, PKCE, no client secret ever in the app),
tokens held by MSAL in Android Keystore-encrypted storage. Uploads with Microsoft Graph `PUT /me/drive/special/approot:/…:/content`
(or a chosen folder) into `WeekQuest/<year>/<Month>/Week_NN/<Goal_Name>/before.jpg`. A WorkManager job with a network
constraint uploads `pending` photos, skips files whose SHA-256 is already uploaded, and only frees local space after Graph confirms the upload.
**Prerequisite:** an app registration in Microsoft Entra (free) to get a client ID and the Android redirect URI.

## 7. Notifications

* Sunday planning reminder at a chosen time; optional follow-up the same evening only if no goals exist yet.
* Per-goal reminders: off / daily / every 2 days / chosen weekdays, at a chosen time; stop automatically when the goal is completed.
* Celebrations: level-ups, achievements, "one more goal to finish this week".
* All alarms are rebuilt on phone restart and app start. A master switch and per-type switches avoid spam.

## 8. Backup

Settings → Backup exports one `.zip` (database + all photos) to anywhere (Drive, Downloads, OneDrive app). Restore replaces the current data after confirmation.

## 9. Phases

| Phase | Contents | Status |
|---|---|---|
| 1 Foundation | Weekly goals, start/complete with photos, XP/levels, achievements (incl. secret), dashboard, 8 charts, scrapbook timeline, reminders, journal, Memory Lane, Mystery Challenge, backup, app lock, themes | **Built** |
| 2 Memories | Year in Review screen + PDF export, OneDrive sync, in-app CameraX viewfinder | Planned |
| 3 World | Life Map (OpenStreetMap, location pins per goal), richer collection room, profile decorations | Planned |
