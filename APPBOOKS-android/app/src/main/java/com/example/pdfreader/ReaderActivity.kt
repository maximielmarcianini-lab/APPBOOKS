package com.example.pdfreader

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.util.Size
import android.view.GestureDetector
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.CircularProgressIndicator
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.slider.Slider
import com.google.android.material.snackbar.Snackbar
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class ReaderActivity : AppCompatActivity() {

    private lateinit var prefs: ReaderPrefs
    private lateinit var bookmarks: BookmarkDb
    private lateinit var bookUri: Uri
    private lateinit var bookKey: String

    private lateinit var root: ReaderTouchLayout
    private lateinit var viewPager: ViewPager2
    private lateinit var continuousList: RecyclerView
    private lateinit var listLayout: LinearLayoutManager
    private lateinit var loading: CircularProgressIndicator
    private lateinit var brightnessOverlay: TextView
    private lateinit var topBar: View
    private lateinit var bottomBar: View
    private lateinit var toolbar: MaterialToolbar
    private lateinit var pageIndicator: TextView
    private lateinit var slider: Slider
    private lateinit var insetsController: WindowInsetsControllerCompat

    private var session: PdfSession? = null
    private var textLayer: PdfTextLayer? = null
    private var pageAdapter: PageAdapter? = null
    private var continuousMode = false
    private var currentPage = 0
    private var chromeVisible = true
    private var sliderTracking = false
    private var bookmarkedPages = mutableSetOf<Int>()

    private var brightnessAtStart = 0f
    private val hideBrightness = Runnable { brightnessOverlay.visibility = View.GONE }

    private var readAloud: ReadAloud? = null
    private var readingAloud = false
    private var readJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent?.data
        if (uri == null) {
            finish()
            return
        }
        bookUri = uri
        bookKey = uri.toString()
        prefs = ReaderPrefs(this)
        bookmarks = BookmarkDb(this)

        setContentView(R.layout.activity_reader)
        root = findViewById(R.id.reader_root)
        viewPager = findViewById(R.id.view_pager)
        continuousList = findViewById(R.id.continuous_list)
        loading = findViewById(R.id.loading)
        brightnessOverlay = findViewById(R.id.brightness_overlay)
        topBar = findViewById(R.id.top_bar)
        bottomBar = findViewById(R.id.bottom_bar)
        toolbar = findViewById(R.id.toolbar)
        pageIndicator = findViewById(R.id.page_indicator)
        slider = findViewById(R.id.page_slider)

        setSupportActionBar(toolbar)
        supportActionBar?.title = ""
        toolbar.setNavigationOnClickListener { finish() }

        // P2: keep the screen on while a book is open, full screen while reading.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setupEdgeToEdge()
        insetsController = WindowCompat.getInsetsController(window, window.decorView)
        insetsController.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        applyOrientation()

        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            // Stable sizes, so the bars do not jump when the system bars hide or show.
            val bars = insets.getInsetsIgnoringVisibility(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            topBar.setPadding(bars.left, bars.top, bars.right, 0)
            bottomBar.setPadding(
                bars.left + dp(16), dp(4), bars.right + dp(16), bars.bottom + dp(8)
            )
            insets
        }

        setupPager()
        setupContinuousList()
        setupSlider()
        root.brightnessListener = brightnessListener

        val restorePage = savedInstanceState?.getInt(STATE_PAGE, -1) ?: -1
        openBook(restorePage)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_PAGE, currentPage)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Rotation is handled here (see the manifest) so the PDF stays open; pages are
        // rendered again for the new screen size.
        if (session != null) showPages(currentPage)
    }

    override fun onDestroy() {
        readAloud?.shutdown()
        readAloud = null
        if (::root.isInitialized) {
            root.removeCallbacks(hideBrightness)
            viewPager.adapter = null
            continuousList.adapter = null
        }
        session?.close()
        session = null
        textLayer?.close()
        textLayer = null
        super.onDestroy()
    }

    // ---------------------------------------------------------------- opening

    private fun openBook(restorePage: Int) {
        loading.visibility = View.VISIBLE
        lifecycleScope.launch {
            val opened = try {
                PdfSession.open(applicationContext, bookUri)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(this@ReaderActivity, R.string.error_open_pdf, Toast.LENGTH_LONG).show()
                finish()
                return@launch
            }
            session = opened
            textLayer = PdfTextLayer(applicationContext, bookUri, opened.pageCount)

            // Works for books opened from other apps too ("Open with APPBOOKS").
            keepAccess(bookUri)
            val saved = prefs.find(bookKey)
            val title = saved?.title?.takeIf { it.isNotBlank() } ?: displayName(bookUri)
            val now = System.currentTimeMillis()
            val entry = saved?.copy(pageCount = opened.pageCount, lastOpened = now)
                ?: RecentBook(bookKey, title, 0, opened.pageCount, now)
            forgetBooks(prefs.upsert(entry))
            supportActionBar?.title = title
            bookmarkedPages = bookmarks.list(bookKey).map { it.page }.toMutableSet()

            val start = (if (restorePage >= 0) restorePage else saved?.page ?: 0)
                .coerceIn(0, opened.pageCount - 1)
            configureSlider(opened.pageCount)
            loading.visibility = View.GONE
            showPages(start)
            if (restorePage < 0 && start > 0) {
                snackbar(getString(R.string.resumed_at_page, start + 1))
            }
            Thumbnails.ensure(applicationContext, bookKey, opened)
        }
    }

    /** Creates the page adapter for the current mode and shows [page]. */
    private fun showPages(page: Int) {
        val s = session ?: return
        continuousMode = prefs.continuousScroll
        viewPager.adapter = null
        continuousList.adapter = null
        val adapter = PageAdapter(s, lifecycleScope, continuousMode, ::viewportSize, ::onPageTap)
        adapter.nightMode = prefs.nightMode
        pageAdapter = adapter
        if (continuousMode) {
            viewPager.visibility = View.GONE
            continuousList.visibility = View.VISIBLE
            continuousList.adapter = adapter
            listLayout.scrollToPositionWithOffset(page, 0)
        } else {
            continuousList.visibility = View.GONE
            viewPager.visibility = View.VISIBLE
            viewPager.adapter = adapter
            viewPager.setCurrentItem(page, false)
        }
        onPageChanged(page)
    }

    private fun viewportSize(): Size {
        val view: View = if (continuousMode) continuousList else viewPager
        val metrics = resources.displayMetrics
        return Size(
            if (view.width > 0) view.width else metrics.widthPixels,
            if (view.height > 0) view.height else metrics.heightPixels,
        )
    }

    // ---------------------------------------------------------------- navigation

    private fun setupPager() {
        viewPager.offscreenPageLimit = 1
        viewPager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                // Ignore stray callbacks (e.g. while the adapter is being replaced).
                if (!continuousMode && position == viewPager.currentItem) onPageChanged(position)
            }
        })
    }

    private fun setupContinuousList() {
        listLayout = LinearLayoutManager(this)
        continuousList.layoutManager = listLayout
        continuousList.setHasFixedSize(true)
        continuousList.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (!continuousMode) return
                // The current page is the one under the upper third of the screen,
                // or the last page once the end of the book is reached.
                val count = recyclerView.adapter?.itemCount ?: return
                val position = if (!recyclerView.canScrollVertically(1) && count > 0) {
                    count - 1
                } else {
                    val child = recyclerView.findChildViewUnder(
                        recyclerView.width / 2f, recyclerView.height * 0.3f
                    ) ?: return
                    recyclerView.getChildAdapterPosition(child)
                }
                if (position != RecyclerView.NO_POSITION && position != currentPage) {
                    onPageChanged(position)
                }
            }
        })
        val tapDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                val width = continuousList.width
                onPageTap(if (width > 0) e.x / width else 0.5f)
                return true
            }
        })
        continuousList.addOnItemTouchListener(object : RecyclerView.SimpleOnItemTouchListener() {
            override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
                tapDetector.onTouchEvent(e)
                return false
            }
        })
    }

    /** P1-4: tap the left/right edge to turn the page, the middle to show or hide the bars. */
    private fun onPageTap(xFraction: Float) {
        when {
            xFraction < TAP_EDGE -> turnPage(-1)
            xFraction > 1f - TAP_EDGE -> turnPage(1)
            else -> setChromeVisible(!chromeVisible)
        }
    }

    private fun turnPage(direction: Int) {
        if (chromeVisible) setChromeVisible(false)
        if (continuousMode) {
            continuousList.smoothScrollBy(0, direction * (continuousList.height * 0.85f).toInt())
        } else {
            val target = currentPage + direction
            if (target in 0 until (viewPager.adapter?.itemCount ?: 0)) {
                viewPager.setCurrentItem(target, true)
            }
        }
    }

    private fun goToPage(page: Int) {
        val s = session ?: return
        val target = page.coerceIn(0, s.pageCount - 1)
        if (continuousMode) {
            listLayout.scrollToPositionWithOffset(target, 0)
            onPageChanged(target)
        } else {
            viewPager.setCurrentItem(target, false)
            onPageChanged(target)
        }
    }

    private fun onPageChanged(page: Int) {
        val s = session ?: return
        currentPage = page
        updateIndicator(page)
        if (!sliderTracking && slider.visibility == View.VISIBLE) {
            slider.value = (page + 1).toFloat()
        }
        invalidateOptionsMenu()
        // P1-1: progress is saved on every page change.
        prefs.updateProgress(bookKey, page, s.pageCount)
    }

    private fun updateIndicator(page: Int) {
        val count = session?.pageCount ?: return
        val percent = (page + 1) * 100 / count
        pageIndicator.text = getString(R.string.page_indicator, page + 1, count, percent)
    }

    // ---------------------------------------------------------------- slider

    private fun setupSlider() {
        slider.setLabelFormatter { value -> getString(R.string.slider_label, value.toInt()) }
        slider.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                if (sliderTracking) updateIndicator(value.toInt() - 1) else goToPage(value.toInt() - 1)
            }
        }
        slider.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) {
                sliderTracking = true
            }

            override fun onStopTrackingTouch(slider: Slider) {
                sliderTracking = false
                goToPage(slider.value.toInt() - 1)
            }
        })
    }

    private fun configureSlider(pageCount: Int) {
        if (pageCount < 2) {
            // Slider needs valueTo > valueFrom.
            slider.visibility = View.GONE
            return
        }
        slider.valueFrom = 1f
        slider.valueTo = pageCount.toFloat()
        slider.stepSize = 1f
        slider.value = 1f
        slider.visibility = View.VISIBLE
    }

    // ---------------------------------------------------------------- bars, immersive mode

    private fun setChromeVisible(visible: Boolean) {
        chromeVisible = visible
        for (bar in listOf(topBar, bottomBar)) {
            bar.animate().cancel()
            if (visible) {
                bar.visibility = View.VISIBLE
                bar.animate().alpha(1f).setDuration(150L).start()
            } else {
                bar.animate().alpha(0f).setDuration(150L).withEndAction {
                    if (!chromeVisible) bar.visibility = View.INVISIBLE
                }.start()
            }
        }
        // P2-8: immersive reading hides the status and navigation bars.
        if (visible) {
            insetsController.show(WindowInsetsCompat.Type.systemBars())
        } else {
            insetsController.hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    // ---------------------------------------------------------------- menu

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.reader_menu, menu)
        return true
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        val marked = currentPage in bookmarkedPages
        menu.findItem(R.id.action_bookmark)?.apply {
            setIcon(if (marked) R.drawable.ic_bookmark else R.drawable.ic_bookmark_border)
            setTitle(if (marked) R.string.bookmark_remove else R.string.bookmark_add)
        }
        menu.findItem(R.id.action_read_aloud)?.setTitle(
            if (readingAloud) R.string.read_aloud_stop else R.string.read_aloud
        )
        menu.findItem(R.id.action_night)?.isChecked = prefs.nightMode
        menu.findItem(R.id.action_continuous)?.isChecked = prefs.continuousScroll
        val orientationItem = when (prefs.orientation) {
            ReaderPrefs.ORIENTATION_PORTRAIT -> R.id.orientation_portrait
            ReaderPrefs.ORIENTATION_LANDSCAPE -> R.id.orientation_landscape
            else -> R.id.orientation_auto
        }
        menu.findItem(orientationItem)?.isChecked = true
        return super.onPrepareOptionsMenu(menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (session == null && item.itemId != android.R.id.home) return true
        when (item.itemId) {
            R.id.action_bookmark -> toggleBookmark()
            R.id.action_bookmarks -> showBookmarks()
            R.id.action_search -> showSearchDialog()
            R.id.action_toc -> showTableOfContents()
            R.id.action_goto -> showGoToDialog()
            R.id.action_read_aloud -> if (readingAloud) stopReadAloud() else startReadAloud()
            R.id.action_night -> toggleNightMode()
            R.id.action_continuous -> {
                prefs.continuousScroll = !prefs.continuousScroll
                showPages(currentPage)
            }
            R.id.orientation_auto -> setOrientation(ReaderPrefs.ORIENTATION_AUTO)
            R.id.orientation_portrait -> setOrientation(ReaderPrefs.ORIENTATION_PORTRAIT)
            R.id.orientation_landscape -> setOrientation(ReaderPrefs.ORIENTATION_LANDSCAPE)
            else -> return super.onOptionsItemSelected(item)
        }
        invalidateOptionsMenu()
        return true
    }

    /** P1-3: inverted pages plus the app's dark theme. */
    private fun toggleNightMode() {
        prefs.nightMode = !prefs.nightMode
        pageAdapter?.nightMode = prefs.nightMode
        // Recreates the screen with the dark theme if it changes; the page is restored.
        AppCompatDelegate.setDefaultNightMode(prefs.appNightMode())
    }

    /** P2-9: orientation lock. */
    private fun setOrientation(value: Int) {
        prefs.orientation = value
        applyOrientation()
    }

    private fun applyOrientation() {
        requestedOrientation = when (prefs.orientation) {
            ReaderPrefs.ORIENTATION_PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            ReaderPrefs.ORIENTATION_LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    // ---------------------------------------------------------------- go to page

    private fun showGoToDialog() {
        val count = session?.pageCount ?: return
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = getString(R.string.goto_hint, count)
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_GO
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.goto_page)
            .setView(wrapInDialogPadding(input))
            .setPositiveButton(R.string.go) { _, _ -> goToTypedPage(input.text.toString()) }
            .setNegativeButton(R.string.cancel, null)
            .create()
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO) {
                goToTypedPage(input.text.toString())
                dialog.dismiss()
                true
            } else {
                false
            }
        }
        showWithKeyboard(dialog, input)
    }

    private fun goToTypedPage(text: String) {
        val number = text.trim().toIntOrNull() ?: return
        goToPage(number - 1)
    }

    // ---------------------------------------------------------------- bookmarks (P2-10)

    private fun toggleBookmark() {
        val page = currentPage
        if (page in bookmarkedPages) {
            bookmarks.remove(bookKey, page)
            bookmarkedPages.remove(page)
            snackbar(getString(R.string.bookmark_removed, page + 1))
            invalidateOptionsMenu()
            return
        }
        val input = EditText(this).apply {
            hint = getString(R.string.bookmark_note_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.bookmark_add_title, page + 1))
            .setView(wrapInDialogPadding(input))
            .setPositiveButton(R.string.save) { _, _ ->
                bookmarks.add(bookKey, page, input.text.toString().trim())
                bookmarkedPages.add(page)
                snackbar(getString(R.string.bookmark_added, page + 1))
                invalidateOptionsMenu()
            }
            .setNegativeButton(R.string.cancel, null)
            .create()
        showWithKeyboard(dialog, input)
    }

    private fun showBookmarks() {
        val list = bookmarks.list(bookKey)
        val builder = MaterialAlertDialogBuilder(this).setTitle(R.string.bookmarks)
        if (list.isEmpty()) {
            builder.setMessage(R.string.bookmarks_empty).setPositiveButton(R.string.ok, null).show()
            return
        }
        val labels = list.map { b ->
            if (b.note.isBlank()) getString(R.string.bookmark_item, b.page + 1)
            else getString(R.string.bookmark_item_note, b.page + 1, b.note)
        }.toTypedArray()
        builder.setItems(labels) { _, which -> goToPage(list[which].page) }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    // ---------------------------------------------------------------- table of contents (P3-13)

    private fun showTableOfContents() {
        val layer = textLayer ?: return
        val working = indefiniteSnackbar(getString(R.string.toc_loading))
        lifecycleScope.launch {
            val entries = try {
                layer.outline()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            working.dismiss()
            if (entries == null) {
                snackbar(getString(R.string.text_error))
                return@launch
            }
            val builder = MaterialAlertDialogBuilder(this@ReaderActivity).setTitle(R.string.toc)
            if (entries.isEmpty()) {
                builder.setMessage(R.string.toc_empty).setPositiveButton(R.string.ok, null).show()
                return@launch
            }
            val labels = entries.map { e ->
                val indent = "    ".repeat(e.depth)
                val title = e.title.ifBlank { "—" }
                if (e.page >= 0) getString(R.string.toc_item, indent, title, e.page + 1) else indent + title
            }.toTypedArray()
            builder.setItems(labels) { _, which ->
                val page = entries[which].page
                if (page >= 0) goToPage(page)
            }.setNegativeButton(R.string.close, null).show()
        }
    }

    // ---------------------------------------------------------------- search (P3-14)

    private fun showSearchDialog() {
        val input = EditText(this).apply {
            hint = getString(R.string.search_hint)
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_SEARCH
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.search)
            .setView(wrapInDialogPadding(input))
            .setPositiveButton(R.string.search) { _, _ -> runSearch(input.text.toString()) }
            .setNegativeButton(R.string.cancel, null)
            .create()
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                dialog.dismiss()
                runSearch(input.text.toString())
                true
            } else {
                false
            }
        }
        showWithKeyboard(dialog, input)
    }

    private fun runSearch(rawQuery: String) {
        val query = rawQuery.trim()
        val s = session ?: return
        val layer = textLayer ?: return
        if (query.length < 2) {
            snackbar(getString(R.string.search_too_short))
            return
        }
        val progress = LinearProgressIndicator(this).apply {
            max = s.pageCount
            isIndeterminate = false
        }
        val status = TextView(this).apply { text = getString(R.string.search_preparing) }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), 0)
            addView(status)
            addView(progress, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) })
        }
        var job: Job? = null
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.searching_for, query))
            .setView(box)
            .setNegativeButton(R.string.cancel) { _, _ -> job?.cancel() }
            .setOnCancelListener { job?.cancel() }
            .show()
        job = lifecycleScope.launch {
            val folded = TextSearch.fold(query)
            val hits = ArrayList<SearchHit>()
            var anyText = false
            try {
                for (i in 0 until s.pageCount) {
                    val text = layer.pageText(i)
                    if (text.isNotBlank()) anyText = true
                    TextSearch.findIn(text, folded, i, hits, MAX_SEARCH_HITS)
                    progress.setProgressCompat(i + 1, false)
                    status.text = getString(R.string.search_progress, i + 1, s.pageCount, hits.size)
                    if (hits.size >= MAX_SEARCH_HITS) break
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                dialog.dismiss()
                snackbar(getString(R.string.text_error))
                return@launch
            }
            dialog.dismiss()
            showSearchResults(query, hits, anyText)
        }
    }

    private fun showSearchResults(query: String, hits: List<SearchHit>, anyText: Boolean) {
        val builder = MaterialAlertDialogBuilder(this)
        if (hits.isEmpty()) {
            builder.setTitle(R.string.search)
                .setMessage(
                    if (anyText) getString(R.string.search_no_results, query)
                    else getString(R.string.no_text_layer)
                )
                .setPositiveButton(R.string.ok, null)
                .show()
            return
        }
        val labels = hits.map { getString(R.string.search_hit, it.page + 1, it.snippet) }.toTypedArray()
        builder.setTitle(resources.getQuantityString(R.plurals.search_results, hits.size, hits.size, query))
            .setItems(labels) { _, which -> goToPage(hits[which].page) }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    // ---------------------------------------------------------------- read aloud (P3-15)

    private fun startReadAloud() {
        readingAloud = true
        if (readAloud == null) {
            readAloud = ReadAloud(this, object : ReadAloud.Listener {
                override fun onFinished() {
                    val s = session ?: return
                    if (!readingAloud) return
                    val next = currentPage + 1
                    if (next < s.pageCount) {
                        goToPage(next)
                        speakPage(next, 0)
                    } else {
                        stopReadAloud()
                    }
                }

                override fun onUnavailable() {
                    snackbar(getString(R.string.tts_unavailable))
                    stopReadAloud()
                }
            })
        }
        snackbar(getString(R.string.tts_starting, currentPage + 1))
        speakPage(currentPage, 0)
    }

    private fun speakPage(page: Int, emptyPagesInARow: Int) {
        val layer = textLayer ?: return
        readJob?.cancel()
        readJob = lifecycleScope.launch {
            val text = try {
                TextSearch.cleanForSpeech(layer.pageText(page))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ""
            }
            if (!readingAloud) return@launch
            if (text.isNotBlank()) {
                readAloud?.speak(text)
                return@launch
            }
            // Blank page: skip it, but stop on a scanned book with no text at all.
            val count = session?.pageCount ?: return@launch
            if (emptyPagesInARow >= MAX_EMPTY_PAGES || page + 1 >= count) {
                snackbar(getString(R.string.no_text_layer))
                stopReadAloud()
            } else {
                goToPage(page + 1)
                speakPage(page + 1, emptyPagesInARow + 1)
            }
        }
    }

    private fun stopReadAloud() {
        readingAloud = false
        readJob?.cancel()
        readAloud?.stop()
        invalidateOptionsMenu()
    }

    // ---------------------------------------------------------------- brightness (P3-11)

    private val brightnessListener = object : ReaderTouchLayout.BrightnessListener {
        override fun onBrightnessStart() {
            brightnessAtStart = currentBrightness()
            root.removeCallbacks(hideBrightness)
            showBrightness(brightnessAtStart)
        }

        override fun onBrightnessChange(delta: Float) {
            brightnessAtStart = (brightnessAtStart + delta * 1.2f).coerceIn(0.02f, 1f)
            val params = window.attributes
            params.screenBrightness = brightnessAtStart
            window.attributes = params
            showBrightness(brightnessAtStart)
        }

        override fun onBrightnessEnd() {
            root.postDelayed(hideBrightness, 800L)
        }
    }

    private fun currentBrightness(): Float {
        val own = window.attributes.screenBrightness
        if (own >= 0f) return own
        return try {
            Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f
        } catch (e: Exception) {
            0.5f
        }
    }

    private fun showBrightness(value: Float) {
        brightnessOverlay.text = getString(R.string.brightness_value, (value * 100).roundToInt())
        brightnessOverlay.visibility = View.VISIBLE
    }

    // ---------------------------------------------------------------- helpers

    private fun wrapInDialogPadding(view: View): View =
        FrameLayout(this).apply {
            setPadding(dp(24), dp(8), dp(24), 0)
            addView(view)
        }

    private fun showWithKeyboard(dialog: AlertDialog, input: EditText) {
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()
        input.requestFocus()
    }

    private fun snackbar(text: String) {
        Snackbar.make(root, text, Snackbar.LENGTH_SHORT).setAnchorView(snackbarAnchor()).show()
    }

    private fun indefiniteSnackbar(text: String): Snackbar =
        Snackbar.make(root, text, Snackbar.LENGTH_INDEFINITE).setAnchorView(snackbarAnchor()).also { it.show() }

    private fun snackbarAnchor(): View? = if (chromeVisible) bottomBar else null

    companion object {
        private const val STATE_PAGE = "page"
        private const val TAP_EDGE = 0.28f
        private const val MAX_SEARCH_HITS = 300
        private const val MAX_EMPTY_PAGES = 5
    }
}
