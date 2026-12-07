package com.example.pdfreader

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.progressindicator.LinearProgressIndicator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Recent books with cover, title and reading progress. */
class RecentsAdapter(
    private val scope: CoroutineScope,
    private val onOpen: (RecentBook) -> Unit,
    private val onRemove: (RecentBook) -> Unit,
) : RecyclerView.Adapter<RecentsAdapter.Holder>() {

    var items: List<RecentBook> = emptyList()
        set(value) {
            field = value
            notifyDataSetChanged()
        }

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val cover: ImageView = view.findViewById(R.id.book_cover)
        val title: TextView = view.findViewById(R.id.book_title)
        val detail: TextView = view.findViewById(R.id.book_detail)
        val progress: LinearProgressIndicator = view.findViewById(R.id.book_progress)
        var coverJob: Job? = null
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_recent, parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val book = items[position]
        val context = holder.itemView.context
        holder.title.text = book.title
        holder.detail.text = if (book.pageCount > 0) {
            context.getString(R.string.recent_detail, book.page + 1, book.pageCount, book.percent)
        } else {
            context.getString(R.string.recent_not_started)
        }
        holder.progress.setProgressCompat(book.percent, false)
        holder.itemView.setOnClickListener { onOpen(book) }
        holder.itemView.setOnLongClickListener {
            onRemove(book)
            true
        }
        bindCover(scope, holder.cover, book)?.let { holder.coverJob = it }
    }

    override fun onViewRecycled(holder: Holder) {
        holder.coverJob?.cancel()
        holder.coverJob = null
    }

    companion object {
        /** Shows the placeholder, then the stored thumbnail once it is loaded. */
        fun bindCover(scope: CoroutineScope, view: ImageView, book: RecentBook): Job? {
            (view.tag as? Job)?.cancel()
            view.setImageResource(R.drawable.cover_placeholder)
            val job = scope.launch {
                val bitmap = Thumbnails.load(view.context, book.uri)
                if (bitmap != null) view.setImageBitmap(bitmap)
            }
            view.tag = job
            return job
        }
    }
}
