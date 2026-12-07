package com.example.pdfreader

import android.graphics.Bitmap
import android.graphics.ColorMatrixColorFilter
import android.util.Size
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Pages of the open PDF, for both reading modes:
 * - paged (ViewPager2): each page fits the screen and can be zoomed;
 * - continuous (vertical RecyclerView): each page fills the width, Kindle-style scrolling.
 *
 * Bitmaps are rendered off the main thread and recycled as soon as a page leaves the screen.
 */
class PageAdapter(
    private val session: PdfSession,
    private val scope: CoroutineScope,
    private val continuous: Boolean,
    private val viewportSize: () -> Size,
    private val onTap: (xFraction: Float) -> Unit,
) : RecyclerView.Adapter<PageAdapter.PageHolder>() {

    /** Night mode inverts the page colours with a ColorMatrix filter (no re-render needed). */
    var nightMode: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            notifyItemRangeChanged(0, itemCount, PAYLOAD_COLORS)
        }

    class PageHolder(view: View) : RecyclerView.ViewHolder(view) {
        val image: ImageView = view.findViewById(R.id.page_image)
        val zoomImage: ZoomableImageView? get() = image as? ZoomableImageView
        var page: Int = RecyclerView.NO_POSITION
        var bitmap: Bitmap? = null
        var hiResBitmap: Bitmap? = null
        var job: Job? = null
        var hiResJob: Job? = null
    }

    override fun getItemCount(): Int = session.pageCount

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PageHolder {
        val layout = if (continuous) R.layout.item_page_continuous else R.layout.item_page
        val view = LayoutInflater.from(parent.context).inflate(layout, parent, false)
        val holder = PageHolder(view)
        holder.zoomImage?.let { zoom ->
            zoom.onSingleTap = onTap
            zoom.onZoomSettled = { scale -> loadHiRes(holder, scale) }
        }
        return holder
    }

    override fun onBindViewHolder(holder: PageHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isNotEmpty() && payloads.all { it == PAYLOAD_COLORS }) {
            applyColors(holder)
        } else {
            onBindViewHolder(holder, position)
        }
    }

    override fun onBindViewHolder(holder: PageHolder, position: Int) {
        clear(holder)
        holder.page = position
        applyColors(holder)

        val viewport = viewportSize()
        val pageW = session.pageWidth(position).toFloat()
        val pageH = session.pageHeight(position).toFloat()
        val targetW: Int
        val targetH: Int
        if (continuous) {
            targetW = viewport.width
            targetH = (viewport.width * pageH / pageW).toInt().coerceAtLeast(1)
            val params = holder.itemView.layoutParams
            if (params.height != targetH) {
                params.height = targetH
                holder.itemView.layoutParams = params
            }
        } else {
            val fit = min(viewport.width / pageW, viewport.height / pageH)
            targetW = (pageW * fit).toInt().coerceAtLeast(1)
            targetH = (pageH * fit).toInt().coerceAtLeast(1)
        }
        val size = capSize(targetW, targetH, MAX_SIDE, MAX_PAGE_PIXELS)

        holder.job = scope.launch {
            val bitmap = session.render(position, size.width, size.height, compact = true)
                ?: return@launch
            if (holder.page != position) {
                bitmap.recycle()
                return@launch
            }
            holder.bitmap = bitmap
            val zoom = holder.zoomImage
            if (zoom != null) zoom.setPageBitmap(bitmap) else holder.image.setImageBitmap(bitmap)
        }
    }

    override fun onViewRecycled(holder: PageHolder) {
        clear(holder)
    }

    /**
     * After zooming, renders the page again at the zoomed size so text stays sharp.
     * Back at 1x, the sharp bitmap is dropped to free memory.
     */
    private fun loadHiRes(holder: PageHolder, scale: Float) {
        val zoom = holder.zoomImage ?: return
        val base = holder.bitmap ?: return
        val page = holder.page
        if (page == RecyclerView.NO_POSITION) return
        holder.hiResJob?.cancel()

        if (scale < HI_RES_THRESHOLD) {
            val hiRes = holder.hiResBitmap ?: return
            zoom.setPageBitmap(base, keepZoom = true)
            hiRes.recycle()
            holder.hiResBitmap = null
            return
        }

        val size = capSize(
            (base.width * scale).toInt(), (base.height * scale).toInt(), MAX_SIDE, MAX_ZOOM_PIXELS
        )
        if (size.width <= base.width) return
        val current = holder.hiResBitmap
        if (current != null && current.width >= size.width * 0.9f) return

        holder.hiResJob = scope.launch {
            // Kept in ARGB_8888: converting a large bitmap would double the peak memory.
            val bitmap = session.render(page, size.width, size.height, compact = false)
                ?: return@launch
            if (holder.page != page) {
                bitmap.recycle()
                return@launch
            }
            val old = holder.hiResBitmap
            holder.hiResBitmap = bitmap
            zoom.setPageBitmap(bitmap, keepZoom = true)
            old?.recycle()
        }
    }

    private fun clear(holder: PageHolder) {
        holder.job?.cancel()
        holder.hiResJob?.cancel()
        holder.job = null
        holder.hiResJob = null
        holder.page = RecyclerView.NO_POSITION
        val zoom = holder.zoomImage
        if (zoom != null) zoom.setPageBitmap(null) else holder.image.setImageDrawable(null)
        holder.bitmap?.recycle()
        holder.hiResBitmap?.recycle()
        holder.bitmap = null
        holder.hiResBitmap = null
    }

    private fun applyColors(holder: PageHolder) {
        holder.image.colorFilter = if (nightMode) NIGHT_FILTER else null
    }

    companion object {
        private const val PAYLOAD_COLORS = "colors"
        private const val HI_RES_THRESHOLD = 1.15f

        // Old GPUs cannot draw bitmaps larger than 4096 px per side.
        private const val MAX_SIDE = 4096
        private const val MAX_PAGE_PIXELS = 6_000_000L
        private const val MAX_ZOOM_PIXELS = 8_000_000L

        /** Inverts colours into a soft dark page: white -> #101010, black -> #EBEBEB. */
        private val NIGHT_FILTER = ColorMatrixColorFilter(
            floatArrayOf(
                -0.86f, 0f, 0f, 0f, 235f,
                0f, -0.86f, 0f, 0f, 235f,
                0f, 0f, -0.86f, 0f, 235f,
                0f, 0f, 0f, 1f, 0f,
            )
        )

        /** Scales a size down to fit both a maximum side and a maximum pixel count. */
        fun capSize(width: Int, height: Int, maxSide: Int, maxPixels: Long): Size {
            var factor = 1f
            val side = max(width, height)
            if (side > maxSide) factor = maxSide.toFloat() / side
            val pixels = width.toFloat() * height * factor * factor
            if (pixels > maxPixels) factor *= sqrt(maxPixels / pixels)
            return Size(
                max(1, (width * factor).toInt()),
                max(1, (height * factor).toInt()),
            )
        }
    }
}
