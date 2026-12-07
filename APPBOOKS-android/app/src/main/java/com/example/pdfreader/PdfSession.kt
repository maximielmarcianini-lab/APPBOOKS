package com.example.pdfreader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.IOException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * An open PDF. PdfRenderer is not thread-safe and allows only one open page at a time,
 * so every call runs on one dedicated background thread.
 */
class PdfSession private constructor(
    private val descriptor: ParcelFileDescriptor,
    private val renderer: PdfRenderer,
    private val executor: ExecutorService,
    private val dispatcher: CoroutineDispatcher,
    private val widths: IntArray,
    private val heights: IntArray,
) {
    @Volatile
    private var closed = false

    val pageCount: Int get() = widths.size

    /** Page size in PDF points (1/72 inch). */
    fun pageWidth(index: Int): Int = widths[index]
    fun pageHeight(index: Int): Int = heights[index]

    /**
     * Renders a page. PdfRenderer only draws into ARGB_8888 bitmaps; with [compact] the result
     * is copied to RGB_565, which halves the memory each cached page keeps.
     * Returns null if the page cannot be rendered (closed document, out of memory).
     */
    suspend fun render(index: Int, width: Int, height: Int, compact: Boolean): Bitmap? =
        withContext(dispatcher) {
            if (closed || index < 0 || index >= pageCount) return@withContext null
            val bitmap = try {
                Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            } catch (e: OutOfMemoryError) {
                return@withContext null
            }
            var page: PdfRenderer.Page? = null
            try {
                page = renderer.openPage(index)
                bitmap.eraseColor(Color.WHITE) // PDF pages are transparent by default
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            } catch (e: Exception) {
                bitmap.recycle()
                return@withContext null
            } catch (e: OutOfMemoryError) {
                bitmap.recycle()
                return@withContext null
            } finally {
                page?.close()
            }
            if (!compact) return@withContext bitmap
            val small = try {
                bitmap.copy(Bitmap.Config.RGB_565, false)
            } catch (e: OutOfMemoryError) {
                null
            }
            if (small == null) {
                bitmap
            } else {
                bitmap.recycle()
                small
            }
        }

    fun close() {
        if (closed) return
        closed = true
        // Queued after any render in progress, so the renderer is never closed mid-render.
        executor.execute {
            try {
                renderer.close()
            } catch (e: Exception) {
            }
            try {
                descriptor.close()
            } catch (e: Exception) {
            }
        }
        executor.shutdown()
    }

    companion object {
        /** Opens a PDF and reads every page size. Throws if it is not a readable PDF. */
        suspend fun open(context: Context, uri: Uri): PdfSession {
            val executor = Executors.newSingleThreadExecutor()
            val dispatcher = executor.asCoroutineDispatcher()
            try {
                return withContext(dispatcher) {
                    val descriptor = context.contentResolver.openFileDescriptor(uri, "r")
                        ?: throw IOException("Cannot open $uri")
                    var renderer: PdfRenderer? = null
                    try {
                        // Throws SecurityException for password-protected PDFs.
                        val opened = PdfRenderer(descriptor)
                        renderer = opened
                        val count = opened.pageCount
                        if (count == 0) throw IOException("PDF has no pages")
                        val widths = IntArray(count)
                        val heights = IntArray(count)
                        for (i in 0 until count) {
                            val page = opened.openPage(i)
                            try {
                                widths[i] = page.width.coerceAtLeast(1)
                                heights[i] = page.height.coerceAtLeast(1)
                            } finally {
                                page.close()
                            }
                        }
                        PdfSession(descriptor, opened, executor, dispatcher, widths, heights)
                    } catch (e: Exception) {
                        try {
                            renderer?.close()
                        } catch (ignored: Exception) {
                        }
                        descriptor.close()
                        throw e
                    }
                }
            } catch (e: Exception) {
                executor.shutdown()
                if (e is CancellationException) throw e
                throw IOException("Cannot open PDF", e)
            }
        }
    }
}
