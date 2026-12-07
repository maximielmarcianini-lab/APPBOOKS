package com.example.pdfreader

import android.content.Context
import android.net.Uri
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext

/** An entry of the PDF's table of contents. page is 0-based, -1 if it points nowhere. */
data class TocEntry(val title: String, val page: Int, val depth: Int)

/**
 * Text and outline of the PDF through PdfBox-Android, which PdfRenderer cannot provide.
 *
 * The document is only loaded the first time text is needed. PdfBox reads a local file with
 * little memory, so the PDF is copied once into the app cache. PDDocument is not thread-safe,
 * so all work runs on one background thread.
 */
class PdfTextLayer(
    private val context: Context,
    private val uri: Uri,
    pageCount: Int,
) {
    private val executor = Executors.newSingleThreadExecutor()
    private val dispatcher = executor.asCoroutineDispatcher()
    private val pageTexts = arrayOfNulls<String>(pageCount)
    private var document: PDDocument? = null
    private var copy: File? = null

    /** Plain text of one page (0-based). Empty for scanned pages without a text layer. */
    suspend fun pageText(index: Int): String = withContext(dispatcher) {
        if (index < 0 || index >= pageTexts.size) return@withContext ""
        pageTexts[index]?.let { return@withContext it }
        val stripper = PDFTextStripper().apply {
            sortByPosition = true
            startPage = index + 1
            endPage = index + 1
        }
        val text = stripper.getText(document()) ?: ""
        pageTexts[index] = text
        text
    }

    /** The PDF outline (bookmarks), flattened with its nesting depth. */
    suspend fun outline(): List<TocEntry> = withContext(dispatcher) {
        val doc = document()
        val root = doc.documentCatalog.documentOutline ?: return@withContext emptyList()
        val result = ArrayList<TocEntry>()

        fun walk(node: PDOutlineNode, depth: Int) {
            for (item in node.children()) {
                if (result.size >= MAX_TOC_ENTRIES) return
                val page = try {
                    item.findDestinationPage(doc)?.let { doc.pages.indexOf(it) } ?: -1
                } catch (e: IOException) {
                    -1
                }
                result.add(TocEntry(item.title?.trim().orEmpty(), page, depth))
                if (depth < MAX_TOC_DEPTH && item.hasChildren()) walk(item, depth + 1)
            }
        }

        walk(root, 0)
        result
    }

    fun close() {
        executor.execute {
            try {
                document?.close()
            } catch (e: IOException) {
            }
            document = null
            copy?.delete()
        }
        executor.shutdown()
    }

    private fun document(): PDDocument {
        document?.let { return it }
        val dir = File(context.cacheDir, "pdfbox").apply { mkdirs() }
        val file = File.createTempFile("book", ".pdf", dir)
        copy = file
        val input = context.contentResolver.openInputStream(uri) ?: throw IOException("Cannot read $uri")
        input.use { source -> file.outputStream().use { source.copyTo(it) } }
        val doc = PDDocument.load(file, MemoryUsageSetting.setupMixed(MAX_MAIN_MEMORY))
        document = doc
        return doc
    }

    companion object {
        private const val MAX_TOC_ENTRIES = 2000
        private const val MAX_TOC_DEPTH = 8
        private const val MAX_MAIN_MEMORY = 16L * 1024 * 1024
    }
}
