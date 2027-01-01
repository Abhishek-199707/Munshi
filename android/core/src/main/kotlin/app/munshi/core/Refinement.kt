// The Fix/Polish pipeline: core/README.md, "Pipeline". It mirrors Sources/MunshiCore/Core.swift and
// must give the same result for the same input.
package app.munshi.core

import java.text.BreakIterator

class MunshiException(message: String) : Exception(message)

enum class Mode(val title: String) {
    FIX("Fix"),
    POLISH("Polish");

    /** The provided instructions, whatever line endings git checked them out with. */
    val systemPrompt: String by lazy {
        val file = "/${name.lowercase()}.txt"
        val stream = Mode::class.java.getResourceAsStream(file) ?: throw MunshiException("Missing $file")
        stream.use { it.readBytes().toString(Charsets.UTF_8) }.replace("\r\n", "\n").trimEnd('\n')
    }
}

/** Receives exactly two messages and returns the model's reply. */
fun interface InferenceBackend {
    fun complete(system: String, user: String): String
}

object Refinement {
    private const val OPEN = "<text>"
    private const val CLOSE = "</text>"

    /** The longest selection Munshi accepts, as on the Mac. */
    const val MAX_CHARACTERS = 4000

    fun userMessage(core: String): String = "$OPEN\n$core\n$CLOSE"

    /** Blank text is returned unchanged without calling the model. */
    fun refine(text: String, mode: Mode, backend: InferenceBackend): String {
        val core = text.trim()
        if (core.isEmpty()) return text
        if (characterCount(core) > MAX_CHARACTERS) {
            throw MunshiException("The text is too long. Select up to $MAX_CHARACTERS characters.")
        }
        val cleaned = clean(backend.complete(mode.systemPrompt, userMessage(core)), core)
        if (cleaned.isEmpty()) throw MunshiException("Empty reply from the local model.")
        if (!looksLikeEdit(cleaned, core, mode)) {
            throw MunshiException("The model's reply was not an edit of your text, so nothing was changed.")
        }
        return text.takeWhile { it.isWhitespace() } + cleaned + text.takeLastWhile { it.isWhitespace() }
    }

    /** Trims the reply and strips echoed markers, a wrapping code fence, then wrapping quotes. */
    fun clean(reply: String, original: String): String {
        var s = reply.trim().removePrefix(OPEN).removeSuffix(CLOSE).trim()
        if (s.length > 6 && s.startsWith("```") && s.endsWith("```")) {
            s = s.substring(3, s.length - 3)
            val newline = s.indexOf('\n')
            if (newline >= 0 && ' ' !in s.substring(0, newline)) s = s.substring(newline + 1)
            s = s.trim()
        }
        for ((open, close) in listOf('"' to '"', '“' to '”')) {
            if (s.length > 1 && s.startsWith(open) && s.endsWith(close) && !original.startsWith(open)) {
                s = s.substring(1, s.length - 1)
            }
        }
        return s
    }

    /** A reply far longer or shorter than the input means the model answered the text instead of editing it. */
    fun looksLikeEdit(output: String, input: String, mode: Mode): Boolean {
        val n = characterCount(input)
        val m = characterCount(output)
        return when (mode) {
            Mode.FIX -> m >= n * 0.5 - 20 && m <= n * 1.5 + 20
            Mode.POLISH -> m >= n * 0.3 - 20 && m <= n * 3.0 + 40
        }
    }

    /** Characters as a reader counts them (like Swift's `count`), so Hindi is measured as on the Mac. */
    private fun characterCount(s: String): Int {
        val characters = BreakIterator.getCharacterInstance()
        characters.setText(s)
        var n = 0
        while (characters.next() != BreakIterator.DONE) n++
        return n
    }
}
