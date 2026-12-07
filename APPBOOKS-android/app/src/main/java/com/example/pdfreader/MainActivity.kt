package com.example.pdfreader

import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.viewpager2.widget.ViewPager2

class MainActivity : AppCompatActivity() {

    private lateinit var emptyState: View
    private lateinit var viewPager: ViewPager2
    private lateinit var pageIndicator: TextView

    private var fileDescriptor: ParcelFileDescriptor? = null
    private var pdfRenderer: PdfRenderer? = null

    // Storage Access Framework: ACTION_OPEN_DOCUMENT, no storage permission needed.
    private val openPdf = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) showPdf(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        emptyState = findViewById(R.id.empty_state)
        viewPager = findViewById(R.id.view_pager)
        pageIndicator = findViewById(R.id.page_indicator)

        findViewById<Button>(R.id.open_button).setOnClickListener { launchPicker() }

        viewPager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                updateIndicator(position)
            }
        })
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.main_menu, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == R.id.action_open) {
            launchPicker()
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    private fun launchPicker() {
        openPdf.launch(arrayOf("application/pdf"))
    }

    private fun showPdf(uri: Uri) {
        var newDescriptor: ParcelFileDescriptor? = null
        try {
            newDescriptor = contentResolver.openFileDescriptor(uri, "r")
                ?: throw IllegalStateException("Cannot open file")
            val newRenderer = PdfRenderer(newDescriptor)
            if (newRenderer.pageCount == 0) {
                newRenderer.close()
                throw IllegalStateException("PDF has no pages")
            }

            closePdf()
            fileDescriptor = newDescriptor
            pdfRenderer = newRenderer

            viewPager.adapter = PdfPageAdapter(newRenderer)
            viewPager.setCurrentItem(0, false)
            emptyState.visibility = View.GONE
            viewPager.visibility = View.VISIBLE
            pageIndicator.visibility = View.VISIBLE
            updateIndicator(0)
        } catch (e: Exception) {
            try {
                newDescriptor?.close()
            } catch (ignored: Exception) {
            }
            Toast.makeText(this, R.string.error_open_pdf, Toast.LENGTH_LONG).show()
        }
    }

    private fun updateIndicator(position: Int) {
        val count = pdfRenderer?.pageCount ?: return
        pageIndicator.text = getString(R.string.page_indicator, position + 1, count)
    }

    private fun closePdf() {
        viewPager.adapter = null
        pdfRenderer?.close()
        pdfRenderer = null
        fileDescriptor?.close()
        fileDescriptor = null
    }

    override fun onDestroy() {
        closePdf()
        super.onDestroy()
    }
}
