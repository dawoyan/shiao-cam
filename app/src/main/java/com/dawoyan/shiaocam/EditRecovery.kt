package com.dawoyan.shiaocam

import android.content.Context
import android.net.Uri
import android.graphics.BitmapFactory
import java.io.File
import java.io.IOException

/** Keeps a durable original until an in-place media edit has completed. */
object EditRecovery {
    private const val PREFS = "edit_recovery"
    private const val URI = "uri"
    private const val BACKUP = "backup"

    @Synchronized
    fun recover(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val uri = prefs.getString(URI, null) ?: return true
        val path = prefs.getString(BACKUP, null) ?: return false
        val backup = File(path)
        if (!backup.isFile || backup.length() == 0L) return false
        return try {
            writeFile(context, Uri.parse(uri), backup)
            if (!prefs.edit().clear().commit()) return false
            backup.delete()
            true
        } catch (e: Exception) { android.util.Log.e("SmartCamEdit", "Recovery failed", e); false }
    }

    @Synchronized
    fun replace(context: Context, uri: Uri, edited: File): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.contains(URI) && !recover(context)) return false
        // Reject an incomplete or unreadable edit before opening the original for writing.
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(edited.absolutePath, bounds)
        if (edited.length() == 0L || bounds.outWidth <= 0 || bounds.outHeight <= 0 || bounds.outMimeType != "image/jpeg") return false
        var backup: File? = null
        var journaled = false
        try {
            backup = File.createTempFile("photo-recovery-", ".jpg", context.filesDir)
            context.contentResolver.openInputStream(uri).use { input ->
                if (input == null) throw IOException("Cannot open original")
                java.io.FileOutputStream(backup).use { out -> input.copyTo(out); out.fd.sync() }
            }
            if (backup.length() == 0L) throw IOException("Original photo is empty")
            if (!prefs.edit().putString(URI, uri.toString()).putString(BACKUP, backup.absolutePath).commit()) throw IOException("Cannot save recovery journal")
            journaled = true
            writeFile(context, uri, edited)
            if (!matches(context, uri, edited)) throw IOException("Saved photo verification failed")
            if (!prefs.edit().clear().commit()) throw IOException("Cannot complete recovery journal")
            journaled = false
            backup.delete()
            return true
        } catch (e: Exception) {
            android.util.Log.e("SmartCamEdit", "Edit replacement failed", e)
            if (journaled) recover(context) else backup?.delete()
            return false
        }
    }

    private fun matches(context: Context, uri: Uri, expected: File): Boolean {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        fun hash(input: java.io.InputStream): ByteArray {
            digest.reset()
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
            return digest.digest()
        }
        val expectedHash = expected.inputStream().use { hash(it) }
        val actualHash = context.contentResolver.openInputStream(uri)?.use { hash(it) } ?: return false
        return java.security.MessageDigest.isEqual(expectedHash, actualHash)
    }

    private fun writeFile(context: Context, uri: Uri, source: File) {
        val fd = context.contentResolver.openFileDescriptor(uri, "rwt") ?: throw IOException("Cannot open photo")
        android.os.ParcelFileDescriptor.AutoCloseOutputStream(fd).use { output ->
            source.inputStream().use { it.copyTo(output) }
            output.flush()
            output.fd.sync()
        }
    }
}
