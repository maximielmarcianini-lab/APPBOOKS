package com.example.pdfreader

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader

class AppBooksApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppCompatDelegate.setDefaultNightMode(ReaderPrefs(this).appNightMode())
        // PdfBox-Android needs this once before extracting text or reading the outline.
        PDFBoxResourceLoader.init(applicationContext)
    }
}
