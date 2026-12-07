package com.example.pdfreader

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import com.google.android.material.progressindicator.LinearProgressIndicator

/** Library screen: "continue reading" card, recent books and the button to open a PDF. */
class MainActivity : AppCompatActivity() {

    private lateinit var prefs: ReaderPrefs
    private lateinit var adapter: RecentsAdapter

    private lateinit var continueCard: MaterialCardView
    private lateinit var continueCover: ImageView
    private lateinit var continueTitle: TextView
    private lateinit var continueDetail: TextView
    private lateinit var continueProgress: LinearProgressIndicator
    private lateinit var recentsHeader: TextView
    private lateinit var recentsList: RecyclerView
    private lateinit var emptyState: View
    private lateinit var openButton: ExtendedFloatingActionButton

    // Storage Access Framework: no storage permission needed.
    private val openPdf = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onPdfPicked(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        setupEdgeToEdge()
        prefs = ReaderPrefs(this)

        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.title = getString(R.string.library_title)

        continueCard = findViewById(R.id.continue_card)
        continueCover = findViewById(R.id.continue_cover)
        continueTitle = findViewById(R.id.continue_title)
        continueDetail = findViewById(R.id.continue_detail)
        continueProgress = findViewById(R.id.continue_progress)
        recentsHeader = findViewById(R.id.recents_header)
        recentsList = findViewById(R.id.recents_list)
        emptyState = findViewById(R.id.empty_state)
        openButton = findViewById(R.id.open_button)

        adapter = RecentsAdapter(lifecycleScope, ::openBook, ::confirmRemove)
        recentsList.layoutManager = LinearLayoutManager(this)
        recentsList.adapter = adapter
        openButton.setOnClickListener { launchPicker() }
        findViewById<View>(R.id.empty_open_button).setOnClickListener { launchPicker() }

        val content = findViewById<View>(R.id.content)
        val listPadding = recentsList.paddingBottom
        val fabMargin = (openButton.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root)) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            content.setPadding(bars.left, bars.top, bars.right, 0)
            recentsList.setPadding(
                recentsList.paddingLeft, recentsList.paddingTop,
                recentsList.paddingRight, listPadding + bars.bottom
            )
            val params = openButton.layoutParams as ViewGroup.MarginLayoutParams
            params.bottomMargin = fabMargin + bars.bottom
            params.rightMargin = fabMargin + bars.right
            openButton.layoutParams = params
            insets
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.main_menu, menu)
        return true
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        menu.findItem(R.id.action_night)?.isChecked = prefs.nightMode
        return super.onPrepareOptionsMenu(menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.action_open -> {
                launchPicker()
                true
            }
            R.id.action_night -> {
                prefs.nightMode = !prefs.nightMode
                AppCompatDelegate.setDefaultNightMode(prefs.appNightMode())
                invalidateOptionsMenu()
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    private fun refresh() {
        val books = prefs.recents()
        val last = books.firstOrNull()
        if (last == null) {
            continueCard.visibility = View.GONE
        } else {
            continueCard.visibility = View.VISIBLE
            continueTitle.text = last.title
            continueDetail.text = if (last.pageCount > 0) {
                getString(R.string.continue_detail, last.page + 1, last.pageCount, last.percent)
            } else {
                getString(R.string.recent_not_started)
            }
            continueProgress.setProgressCompat(last.percent, false)
            RecentsAdapter.bindCover(lifecycleScope, continueCover, last)
            continueCard.setOnClickListener { openBook(last) }
            continueCard.setOnLongClickListener {
                confirmRemove(last)
                true
            }
        }
        val others = books.drop(1)
        adapter.items = others
        recentsHeader.visibility = if (others.isEmpty()) View.GONE else View.VISIBLE
        emptyState.visibility = if (books.isEmpty()) View.VISIBLE else View.GONE
        openButton.visibility = if (books.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun launchPicker() {
        try {
            openPdf.launch(arrayOf("application/pdf"))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, R.string.error_no_picker, Toast.LENGTH_LONG).show()
        }
    }

    private fun onPdfPicked(uri: Uri) {
        keepAccess(uri)
        val key = uri.toString()
        val now = System.currentTimeMillis()
        val book = prefs.find(key)?.copy(lastOpened = now)
            ?: RecentBook(key, displayName(uri), 0, 0, now)
        forgetBooks(prefs.upsert(book))
        startActivity(Intent(this, ReaderActivity::class.java).setData(uri))
    }

    private fun openBook(book: RecentBook) {
        startActivity(Intent(this, ReaderActivity::class.java).setData(Uri.parse(book.uri)))
    }

    private fun confirmRemove(book: RecentBook) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.remove_recent_title)
            .setMessage(getString(R.string.remove_recent_message, book.title))
            .setPositiveButton(R.string.remove) { _, _ ->
                prefs.remove(book.uri)
                forgetBooks(listOf(book))
                refresh()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }
}
