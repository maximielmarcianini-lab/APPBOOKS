package com.example.pdfreader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Cover thumbnails (first page) stored as small JPEG files in the app's private storage. */
object Thumbnails {

    private const val WIDTH = 240

    private fun file(context: Context, uri: String): File {
        val digest = MessageDigest.getInstance("SHA-1").digest(uri.toByteArray())
        val name = digest.joinToString("") { "%02x".format(it) }
        return File(File(context.filesDir, "thumbs"), "$name.jpg")
    }

    suspend fun load(context: Context, uri: String): Bitmap? = withContext(Dispatchers.IO) {
        val f = file(context, uri)
        if (!f.exists()) return@withContext null
        try {
            BitmapFactory.decodeFile(f.path)
        } catch (e: OutOfMemoryError) {
            null
        }
    }

    /** Creates the thumbnail from an open document if it does not exist yet. */
    suspend fun ensure(context: Context, uri: String, session: PdfSession) {
        val f = file(context, uri)
        if (withContext(Dispatchers.IO) { f.exists() }) return
        val height = (WIDTH.toFloat() * session.pageHeight(0) / session.pageWidth(0)).toInt()
            .coerceIn(1, WIDTH * 3)
        val bitmap = session.render(0, WIDTH, height, compact = false) ?: return
        withContext(Dispatchers.IO) {
            try {
                f.parentFile?.mkdirs()
                f.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            } catch (e: Exception) {
                f.delete()
            } finally {
                bitmap.recycle()
            }
        }
    }

    fun delete(context: Context, uri: String) {
        file(context, uri).delete()
    }
}
