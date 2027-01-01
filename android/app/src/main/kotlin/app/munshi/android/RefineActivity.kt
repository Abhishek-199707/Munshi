// The panel over the app the text is in. Android starts it from the menu for selected text, and
// puts back the text it returns. Nothing changes until the user taps Insert.
package app.munshi.android

import android.app.Activity
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.os.SystemClock
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.munshi.core.Engine
import app.munshi.core.Mode
import app.munshi.core.MunshiException

class RefineActivity : Activity() {
    private val app get() = application as MunshiApp
    private val call = Engine.Call()
    private val mode by lazy { if (intent.component?.className?.endsWith(".Polish") == true) Mode.POLISH else Mode.FIX }
    private lateinit var content: LinearLayout
    private val startedAt = SystemClock.elapsedRealtime()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setFinishOnTouchOutside(false)
        content = column(20)
        setContentView(content)
        app.keepEngine()

        val text = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString().orEmpty()
        val model = app.modelInUse()
        when {
            text.isBlank() -> showMessage("No text was selected.")
            model == null -> showMessage("Munshi needs an AI model first. Open Munshi to download one.") {
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                finish()
            }
            else -> {
                showWorking()
                app.worker.execute {
                    val result = try {
                        Result.success(app.engine.refine(text, mode, app.fileOf(model), call))
                    } catch (e: Exception) {
                        Result.failure(e)
                    }
                    app.main.post { if (!isFinishing && !isDestroyed) result.fold(::showResult, ::showError) }
                }
            }
        }
    }

    override fun onDestroy() {
        // Also stops the model when the user goes back before it is done.
        call.cancel()
        app.releaseEngine()
        super.onDestroy()
    }

    private fun title(text: String): TextView {
        content.removeAllViews()
        return label(text, 19f, bold = true).also(content::addView)
    }

    private fun showWorking() {
        title(if (mode == Mode.FIX) "Fixing your text…" else "Polishing your text…")
        val seconds = label("").also(content::addView)
        content.addView(button("Cancel", ::finish))
        // Counting seconds show that Munshi is still working, however long the model takes.
        val count = object : Runnable {
            override fun run() {
                if (isDestroyed || seconds.parent == null) return
                seconds.text = "${(SystemClock.elapsedRealtime() - startedAt) / 1000} s. The first time takes longer."
                app.main.postDelayed(this, 1000)
            }
        }
        count.run()
    }

    private fun showResult(text: String) {
        title(if (mode == Mode.FIX) "Your text is fixed" else "Your text is polished")
        val preview = label(text.trim(), 16f).apply { setTextIsSelectable(true) }
        content.addView(
            ScrollView(this).apply { addView(preview) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f),
        )
        val buttons = row()
        buttons.addView(button("Don't insert", ::finish))
        buttons.addView(button("Copy") { copy(text); finish() })
        // Some text, such as a web page, can be read but not replaced.
        if (!intent.getBooleanExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, false)) {
            buttons.addView(button("Insert") {
                setResult(RESULT_OK, Intent().putExtra(Intent.EXTRA_PROCESS_TEXT, text))
                finish()
            })
        }
        content.addView(buttons)
    }

    private fun showError(e: Throwable) =
        showMessage(if (e is MunshiException) e.message!! else "Something went wrong (${e.javaClass.simpleName}).")

    private fun showMessage(message: String, open: (() -> Unit)? = null) {
        title("Nothing was changed")
        content.addView(label(message))
        val buttons = row()
        buttons.addView(button("Close", ::finish))
        open?.let { buttons.addView(button("Open Munshi", it)) }
        content.addView(buttons)
    }

    private fun copy(text: String) {
        val clip = ClipData.newPlainText("Munshi", text)
        // Keeps it out of the preview that Android shows of copied text.
        if (Build.VERSION.SDK_INT >= 33) {
            clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        }
        getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    }
}
