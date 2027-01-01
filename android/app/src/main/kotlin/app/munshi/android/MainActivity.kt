// The Munshi screen: how to use it, and the AI models.
package app.munshi.android

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import app.munshi.core.Catalog
import app.munshi.core.CatalogModel
import app.munshi.core.gigabytes
import java.net.URI

class MainActivity : Activity() {
    private val app get() = application as MunshiApp
    private lateinit var content: LinearLayout
    private val tick = Runnable { show() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        content = column(20)
        setContentView(ScrollView(this).apply {
            fitsSystemWindows = true
            addView(content)
        })
    }

    override fun onResume() {
        super.onResume()
        show()
    }

    override fun onPause() {
        app.main.removeCallbacks(tick)
        super.onPause()
    }

    private fun show() {
        app.main.removeCallbacks(tick)
        content.removeAllViews()
        val inUse = app.modelInUse()
        content.addView(label("Munshi", 26f, bold = true))
        content.addView(
            label(
                if (inUse == null) "Not ready yet. Download an AI model below to get started."
                else "Ready. In any app, select text, open the ⋮ menu if needed, and choose Munshi: Fix or Munshi: Polish.",
            ),
        )
        content.addView(label("Fix corrects spelling and grammar and keeps your own words. Hinglish stays Hinglish."))
        content.addView(label("Polish rewrites as clear, professional English, also from Hindi or Hinglish."))

        content.addView(label("AI model", 19f, bold = true))
        val hosts = app.models.map { URI(it.url).host }.distinct().joinToString()
        content.addView(
            label(
                "A one-time download from $hosts, which starts only when you tap Download. After that Munshi works " +
                    "offline, and your text never leaves this phone.",
            ),
        )
        val recommended = Catalog.recommended(app.models, app.ramGB)
        for (model in app.models) addModel(model, model == recommended, model == inUse)
        app.downloadError?.let { content.addView(label("⚠ $it", bold = true)) }
        if (app.download != null) app.main.postDelayed(tick, 1000)
    }

    private fun addModel(model: CatalogModel, recommended: Boolean, inUse: Boolean) {
        val fits = model.minRamGB <= app.ramGB
        val notes = listOfNotNull(
            gigabytes(model.sizeBytes),
            "recommended".takeIf { recommended },
            "in use".takeIf { inUse },
            "needs a phone with ${model.minRamGB} GB of memory".takeUnless { fits },
        )
        content.addView(label(model.name, 17f, bold = true))
        content.addView(label(notes.joinToString(" · ")))

        val download = app.download
        if (download?.model == model) {
            val percent = (download.received * 100 / model.sizeBytes).toInt()
            content.addView(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { progress = percent })
            content.addView(label("$percent%. You can leave Munshi while it downloads."))
            content.addView(button("Cancel") { download.cancelled = true })
        } else if (app.isInstalled(model)) {
            val buttons = row()
            if (!inUse) buttons.addView(button("Use") { app.pick = model.id; show() })
            buttons.addView(button("Delete") { confirmDelete(model) })
            content.addView(buttons)
        } else if (fits) {
            content.addView(button("Download") { startDownload(model) }.apply { isEnabled = download == null })
        }
    }

    private fun startDownload(model: CatalogModel) {
        if (app.download != null) return
        app.download = MunshiApp.Download(model)
        app.downloadError = null
        // Only for showing the progress: the download works without it.
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
        }
        startForegroundService(Intent(this, DownloadService::class.java))
        show()
    }

    private fun confirmDelete(model: CatalogModel) {
        AlertDialog.Builder(this)
            .setMessage("Delete ${model.name} and free ${gigabytes(model.sizeBytes)}?")
            .setNegativeButton("Keep", null)
            .setPositiveButton("Delete") { _, _ ->
                app.worker.execute {
                    app.engine.stop()
                    app.fileOf(model).delete()
                    app.main.post { if (!isDestroyed) show() }
                }
            }
            .show()
    }
}
