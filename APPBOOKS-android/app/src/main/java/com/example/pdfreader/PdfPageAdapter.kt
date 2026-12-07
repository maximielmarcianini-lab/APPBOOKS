package com.example.pdfreader

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.ImageView
import androidx.recyclerview.widget.RecyclerView

class PdfPageAdapter(
    private val renderer: PdfRenderer
) : RecyclerView.Adapter<PdfPageAdapter.PageViewHolder>() {

    class PageViewHolder(val imageView: ImageView) : RecyclerView.ViewHolder(imageView)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PageViewHolder {
        val imageView = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_page, parent, false) as ImageView
        return PageViewHolder(imageView)
    }

    override fun onBindViewHolder(holder: PageViewHolder, position: Int) {
        holder.imageView.setImageBitmap(renderPage(holder, position))
    }

    override fun getItemCount(): Int = renderer.pageCount

    private fun renderPage(holder: PageViewHolder, position: Int): Bitmap? {
        val page = renderer.openPage(position)
        try {
            // Render at screen width, keeping the page's aspect ratio.
            val width = holder.imageView.resources.displayMetrics.widthPixels.coerceAtLeast(1)
            val pageWidth = page.width.coerceAtLeast(1)
            // Cap the height so a very tall page cannot allocate a huge bitmap.
            val height = (width.toFloat() * page.height / pageWidth).toInt().coerceIn(1, width * 4)
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.WHITE) // PDF pages are transparent by default
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            return bitmap
        } catch (e: OutOfMemoryError) {
            return null // Leave the page blank instead of crashing.
        } finally {
            page.close()
        }
    }
}
