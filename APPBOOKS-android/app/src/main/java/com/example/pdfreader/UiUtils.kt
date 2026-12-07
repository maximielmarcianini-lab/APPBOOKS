package com.example.pdfreader

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.core.view.WindowCompat
import kotlin.math.roundToInt

fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

fun Context.isNightTheme(): Boolean =
    (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

/**
 * Draws the app behind the status and navigation bars (Android 15 forces this for
 * targetSdk 35, so doing it on every version keeps the layout the same everywhere).
 * Views add the bar sizes as padding through window insets.
 */
fun Activity.setupEdgeToEdge() {
    WindowCompat.setDecorFitsSystemWindows(window, false)
    val light = !isNightTheme()
    // Before API 23 (status) and 27 (navigation) bar icons are always white, so keep a scrim.
    window.statusBarColor =
        if (Build.VERSION.SDK_INT >= 23 || !light) Color.TRANSPARENT else SCRIM
    window.navigationBarColor =
        if (Build.VERSION.SDK_INT >= 27 || !light) Color.TRANSPARENT else SCRIM
    WindowCompat.getInsetsController(window, window.decorView).apply {
        isAppearanceLightStatusBars = light
        isAppearanceLightNavigationBars = light
    }
}

private const val SCRIM = 0x66000000

/** File name of a document without the .pdf extension. */
fun Context.displayName(uri: Uri): String {
    var name: String? = null
    try {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) name = c.getString(0)
        }
    } catch (e: Exception) {
    }
    val raw = name ?: uri.lastPathSegment?.substringAfterLast('/') ?: "PDF"
    return if (raw.endsWith(".pdf", ignoreCase = true)) raw.dropLast(4) else raw
}

/** Keeps read access to a document across restarts (Storage Access Framework). */
fun Context.keepAccess(uri: Uri) {
    try {
        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    } catch (e: SecurityException) {
        // Not persistable (for example opened from another app): works until the app closes.
    }
}

/** Releases what a book removed from the recent list was holding. */
fun Context.forgetBooks(books: List<RecentBook>) {
    for (book in books) {
        try {
            contentResolver.releasePersistableUriPermission(
                Uri.parse(book.uri), Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (e: SecurityException) {
        }
        Thumbnails.delete(this, book.uri)
    }
}
