package za.co.weekquest.data

import android.content.Context
import android.net.Uri
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** One-file backup: the database plus every photo, zipped. */
object Backup {
    fun export(ctx: Context, to: Uri): Int {
        Repo.db.rawQuery("PRAGMA wal_checkpoint(FULL)", null).use { it.moveToFirst() }
        var files = 0
        ctx.contentResolver.openOutputStream(to)!!.use { os ->
            ZipOutputStream(os).use { zip ->
                zip.putNextEntry(ZipEntry("weekquest.db"))
                Repo.dbFile().inputStream().use { it.copyTo(zip) }
                zip.closeEntry(); files++
                val root = Repo.photosDir()
                root.walkTopDown().filter { it.isFile }.forEach { f ->
                    zip.putNextEntry(ZipEntry("photos/" + f.relativeTo(root).path))
                    f.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry(); files++
                }
            }
        }
        return files
    }

    /** Replaces current data with the backup. Photo paths are rewritten to this phone's storage. */
    fun restore(ctx: Context, from: Uri) {
        val tmp = File(ctx.cacheDir, "restore").apply { deleteRecursively(); mkdirs() }
        var hasDb = false
        ctx.contentResolver.openInputStream(from)!!.use { ins ->
            ZipInputStream(ins).use { zip ->
                var e = zip.nextEntry
                while (e != null) {
                    val out = File(tmp, e.name).canonicalFile
                    require(out.path.startsWith(tmp.canonicalPath)) { "Bad backup file" }
                    if (!e.isDirectory) {
                        out.parentFile?.mkdirs()
                        out.outputStream().use { zip.copyTo(it) }
                        if (e.name == "weekquest.db") hasDb = true
                    }
                    e = zip.nextEntry
                }
            }
        }
        require(hasDb) { "This file is not a WeekQuest backup" }
        Repo.close()
        val dbFile = Repo.dbFile()
        File(dbFile.path + "-wal").delete(); File(dbFile.path + "-shm").delete()
        File(tmp, "weekquest.db").copyTo(dbFile, overwrite = true)
        val photos = Repo.photosDir()
        photos.deleteRecursively(); photos.mkdirs()
        File(tmp, "photos").takeIf { it.exists() }?.copyRecursively(photos, overwrite = true)
        tmp.deleteRecursively()
        Repo.reopen()
        // re-point photo paths at this install's folder
        val c = Repo.db.rawQuery("SELECT id, path FROM photos", null)
        c.use {
            while (it.moveToNext()) {
                val old = it.getString(1)
                val idx = old.indexOf("/photos/")
                if (idx >= 0) {
                    val fixed = File(photos, old.substring(idx + 8)).path
                    Repo.db.execSQL("UPDATE photos SET path=? WHERE id=?", arrayOf<Any>(fixed, it.getLong(0)))
                }
            }
        }
        Repo.db.rawQuery("SELECT id, cover_uri FROM goals WHERE cover_uri IS NOT NULL", null).use {
            while (it.moveToNext()) {
                val old = it.getString(1)
                val idx = old.indexOf("/photos/")
                if (idx >= 0) {
                    val fixed = File(photos, old.substring(idx + 8)).path
                    Repo.db.execSQL("UPDATE goals SET cover_uri=? WHERE id=?", arrayOf<Any>(fixed, it.getLong(0)))
                }
            }
        }
        Repo.bump()
    }
}
