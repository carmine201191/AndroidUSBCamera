package com.jiangdg.demo

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.TimeUnit

/**
 * After an abnormal close (Java exception or native crash) the next start shows the error lines
 * of the app log, with a button to copy them, so they can be sent for diagnosis.
 * Reading the log of the own app needs no permission.
 */
object CrashReport {
    private const val PREFS = "crash_report"
    private const val KEY_LAST = "last_shown"
    private val MARKERS = listOf("FATAL EXCEPTION", "Fatal signal", "SIGSEGV", "SIGABRT", "backtrace:")

    fun showIfCrashed(activity: Activity) {
        Thread {
            val log = try {
                val p = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-t", "600", "*:W"))
                val text = p.inputStream.bufferedReader().readText()
                p.waitFor(2, TimeUnit.SECONDS)
                text
            } catch (e: Throwable) {
                return@Thread
            }
            val idx = MARKERS.map { log.lastIndexOf(it) }.maxOrNull() ?: -1
            if (idx < 0) return@Thread
            // from some lines before the first marker of the last crash
            val start = log.lastIndexOf('\n', maxOf(0, idx - 1500)).coerceAtLeast(0)
            var report = log.substring(start).trim()
            if (report.length > 6000) report = report.substring(0, 6000)
            val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val id = report.hashCode().toString()
            if (prefs.getString(KEY_LAST, null) == id) return@Thread
            prefs.edit().putString(KEY_LAST, id).apply()
            activity.runOnUiThread {
                if (activity.isFinishing) return@runOnUiThread
                val tv = TextView(activity).apply {
                    text = report
                    textSize = 10f
                    setTextIsSelectable(true)
                    setPadding(24, 16, 24, 16)
                }
                AlertDialog.Builder(activity)
                    .setTitle("L'app si è chiusa in modo anomalo")
                    .setView(ScrollView(activity).apply { addView(tv) })
                    .setPositiveButton("Copia") { _, _ ->
                        val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("errore", report))
                        Toast.makeText(activity, "Copiato", Toast.LENGTH_SHORT).show()
                    }
                    .setNegativeButton("Chiudi", null)
                    .show()
            }
        }.start()
    }
}
