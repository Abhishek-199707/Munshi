package app.munshi.core

import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.*
import org.junit.jupiter.api.Assumptions.assumeTrue

class RefinementTest {
    @Test fun `sends the instructions and the marked text, and restores the whitespace`() {
        val sent = mutableListOf<String>()
        val result = Refinement.refine("\n  helo world \n", Mode.FIX) { system, user ->
            sent += system; sent += user
            "Hello world."
        }
        assertEquals(listOf(Mode.FIX.systemPrompt, "<text>\nhelo world\n</text>"), sent)
        assertEquals("\n  Hello world. \n", result)
    }

    @Test fun `instructions are the shared files`() {
        for (mode in Mode.entries) {
            val shared = File("../../core/prompts/${mode.name.lowercase()}.txt").readText()
            assertEquals(shared.replace("\r\n", "\n").trimEnd('\n'), mode.systemPrompt)
        }
        assertNotEquals(Mode.FIX.systemPrompt, Mode.POLISH.systemPrompt)
    }

    @Test fun `blank and too long text never reach the model`() {
        assertEquals(" \n", Refinement.refine(" \n", Mode.POLISH) { _, _ -> fail("called") })
        assertFailsWith<MunshiException> { Refinement.refine("a".repeat(4001), Mode.FIX) { _, _ -> fail("called") } }
    }

    @Test fun `empty replies and answers are refused`() {
        for (reply in listOf("", "<text>\n</text>", "\"\"")) {
            assertFailsWith<MunshiException> { Refinement.refine("helo", Mode.FIX) { _, _ -> reply } }
        }
        val e = assertFailsWith<MunshiException> {
            Refinement.refine("what is the capital of france", Mode.FIX) { _, _ -> "Paris. ".repeat(30) }
        }
        assertContains(e.message!!, "not an edit")
    }

    @Test fun `cleans the reply`() {
        for ((reply, original, expected) in listOf(
            Triple("<text>\n```\nHello.\n```\n</text>", "helo", "Hello."),
            Triple("```text\nHello.\n```", "helo", "Hello."),
            Triple("“Hello.”", "helo", "Hello."),
            Triple("\"Hello.\"", "\"helo\"", "\"Hello.\""),
            Triple("Use the <text> tag.", "use the <text> tag", "Use the <text> tag."),
        )) assertEquals(expected, Refinement.clean(reply, original))
    }

    @Test fun `length is measured in characters as the reader sees them`() {
        val input = "कि".repeat(8)
        assertTrue(Refinement.looksLikeEdit("a".repeat(32), input, Mode.FIX))
        assertFalse(Refinement.looksLikeEdit("a".repeat(33), input, Mode.FIX))
    }
}

private fun entry(id: String, min: Int, rec: Int, url: String = "https://example.com/a", file: String = "$id.gguf") =
    """{"id":"$id","name":"$id","file":${org.json.JSONObject.quote(file)},"url":"$url","sha256":"ab","size_bytes":1,"min_ram_gb":$min,"recommended_ram_gb":$rec}"""

private fun parse(vararg entries: String) = Catalog.parse("""{"version":1,"models":[${entries.joinToString()}]}""")

class CatalogTest {
    private val models = parse(entry("small", 8, 8), entry("large", 16, 24), entry("twin", 16, 24))

    @Test fun `recommends the most capable model that is comfortable in memory`() {
        assertEquals("large", Catalog.recommended(models, 32)?.id)
        assertEquals("small", Catalog.recommended(models, 16)?.id)
        assertNull(Catalog.recommended(models, 4))
        assertEquals("large", Catalog.recommended(models.drop(1), 16)?.id)
    }

    @Test fun `uses the pick, then the recommendation, then anything, if installed`() {
        fun use(ram: Int, pick: String?, vararg installed: String) =
            Catalog.inUse(models, ram, pick) { it.id in installed }?.id
        assertEquals("large", use(8, "large", "small", "large"))
        assertEquals("small", use(8, "large", "small"))
        assertEquals("twin", use(8, null, "twin"))
        assertNull(use(8, "small"))
    }

    @Test fun `refuses unsafe entries`() {
        for (bad in listOf(
            entry("a", 8, 8, url = "http://example.com/a"),
            entry("a", 8, 8, url = "file:///a"),
            entry("a", 8, 8, file = "../a"),
            entry("a", 8, 8, file = "b/a"),
            entry("a", 8, 8).replace("\"size_bytes\":1", "\"size_bytes\":\"1\""),
        )) assertFailsWith<MunshiException>(bad) { parse(bad) }
    }

    @Test fun `the shipped catalogue is valid`() {
        val shipped = Catalog.parse(File("../app/src/main/assets/catalog.json").readText())
        assertEquals("gemma4-e2b", Catalog.recommended(shipped, 8)?.id)
        assertTrue(shipped.all { it.sha256.length == 64 && it.url.startsWith("https://") })
    }
}

class DownloaderTest {
    private val content = ByteArray(300_000) { it.toByte() }
    private val sha = MessageDigest.getInstance("SHA-256").digest(content).joinToString("") { "%02x".format(it) }
    private val folder: File = Files.createTempDirectory("munshi").toFile()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/model") { it.sendResponseHeaders(200, content.size.toLong()); it.responseBody.use { b -> b.write(content) } }
        // Sends at most 100,000 bytes, then drops the connection, and can continue.
        createContext("/shaky") {
            val from = it.requestHeaders.getFirst("Range")?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
            starts += from
            if (from > 0) it.responseHeaders.add("Content-Range", "bytes $from-${content.size - 1}/${content.size}")
            it.sendResponseHeaders(if (from > 0) 206 else 200, (content.size - from).toLong())
            runCatching { it.responseBody.write(content, from, minOf(100_000, content.size - from)); it.responseBody.flush() }
            it.close()
        }
        start()
    }
    private val starts = mutableListOf<Int>()
    private fun model(path: String = "model", sha256: String = sha, size: Long = content.size.toLong()) =
        CatalogModel("m", "M", "m.gguf", "http://127.0.0.1:${server.address.port}/$path", sha256, size, 1, 1)

    @AfterTest fun clean() { server.stop(0); folder.deleteRecursively() }

    @Test fun `keeps a file that matches`() {
        var last = 0L
        Downloader.download(model(), folder) { last = it }
        assertContentEquals(content, File(folder, "m.gguf").readBytes())
        assertEquals(content.size.toLong(), last)
        assertEquals(1, folder.list()!!.size)
    }

    @Test fun `continues where it stopped when the connection is lost`() {
        Downloader.download(model("shaky"), folder, retryWaitMs = 1)
        assertContentEquals(content, File(folder, "m.gguf").readBytes())
        assertEquals(0, starts.first())
        assertTrue(starts.size > 2 && starts.drop(1).all { it > 0 }, "$starts")
    }

    @Test fun `continues what an earlier run left, and checks all of it`() {
        val part = File(folder, "m.gguf.part")
        part.writeBytes(content.copyOf(250_000))
        Downloader.download(model("shaky"), folder, retryWaitMs = 1)
        assertEquals(250_000, starts.first())
        assertContentEquals(content, File(folder, "m.gguf").readBytes())
        File(folder, "m.gguf").delete()
        part.writeBytes(ByteArray(250_000))
        assertFailsWith<MunshiException> { Downloader.download(model("shaky"), folder, retryWaitMs = 1) }
        assertEquals(0, folder.list()!!.size)
    }

    @Test fun `keeps what it has when the connection does not come back`() {
        val part = File(folder, "m.gguf.part").apply { writeBytes(content.copyOf(1000)) }
        val gone = model()
        server.stop(0)
        assertFailsWith<MunshiException> { Downloader.download(gone, folder, retryWaitMs = 1) }
        assertEquals(1000, part.length())
    }

    @Test fun `keeps nothing when anything is wrong`() {
        for (bad in listOf(model(sha256 = "0".repeat(64)), model(size = 5), model(size = 299_999), model(path = "missing"))) {
            assertFailsWith<MunshiException> { Downloader.download(bad, folder) }
            assertEquals(0, folder.list()!!.size)
        }
        var seen = 0L
        assertFailsWith<MunshiException> { Downloader.download(model(), folder, { seen > 0 }) { seen = it } }
        assertEquals(0, folder.list()!!.size)
    }
}

class CoresTest {
    @Test fun `picks the faster half, and nothing when the speeds are unknown`() {
        val cpus = Files.createTempDirectory("munshi").toFile()
        val n = Runtime.getRuntime().availableProcessors()
        assumeTrue(n >= 4, "too few cores")
        assertEquals(emptyList(), fastCores(cpus))
        fun speed(core: Int, value: Int) = File(cpus, "cpu$core/cpufreq/cpuinfo_max_freq").apply { parentFile.mkdirs() }.writeText("$value\n")
        for (core in 0 until n) speed(core, 100)
        assertEquals((n - n / 2 until n).toList(), fastCores(cpus))
        speed(0, 200)
        assertEquals(listOf(0) + (n - n / 2 + 1 until n), fastCores(cpus))
        cpus.deleteRecursively()
    }
}

/** With the real engine: set MUNSHI_TEST_ENGINE to a llama-server and MUNSHI_TEST_MODEL to a model. */
class RealEngineTest {
    private val program = System.getenv("MUNSHI_TEST_ENGINE")?.let(::File)
    private val model = System.getenv("MUNSHI_TEST_MODEL")?.let(::File)

    private val prepared: File = Files.createTempDirectory("munshi").toFile()

    private fun withEngine(work: (Engine, File) -> Unit) {
        assumeTrue(program != null && model != null, "no engine given")
        val engine = Engine(program!!, program.parentFile, prepared, cores = listOf(0, 1))
        try { work(engine, model!!) } finally { engine.stop(); prepared.deleteRecursively() }
    }

    /** Works with any model, also one too small to edit anything: its reply may then be refused. */
    @Test fun `starts, answers, cancels and starts again`() = withEngine { engine, model ->
        fun ask(text: String, call: Engine.Call = Engine.Call()): String = try {
            engine.refine(text, Mode.FIX, model, call)
        } catch (e: MunshiException) {
            e.message!!
        }
        fun answered(reply: String) =
            assertTrue("did not" !in reply && "HTTP" !in reply && "stopped" !in reply && "start" !in reply, reply)
        answered(ask("hello"))
        assertEquals("Cancelled.", ask("hello", Engine.Call().apply { cancel() }))
        val call = Engine.Call()
        Thread { Thread.sleep(50); call.cancel() }.start()
        assertEquals("Cancelled.", ask("please check this sentense. ".repeat(40), call))
        answered(ask("hello"))
        engine.stop()
        answered(ask("hello"))
    }

    @Test fun `reads the instructions once per mode, also after a restart or with a damaged file`() = withEngine { engine, model ->
        fun ask(mode: Mode) = try { engine.refine("hello", mode, model) } catch (e: MunshiException) { e.message!! }
        fun files() = prepared.listFiles()!!.associate { it.name to it.lastModified() }
        File(prepared, "from-an-older-version.bin").writeText("old")
        val first = listOf(ask(Mode.FIX), ask(Mode.POLISH))
        val saved = files()
        assertEquals(2, saved.size)
        engine.stop()
        assertEquals(first, listOf(ask(Mode.FIX), ask(Mode.POLISH)))
        assertEquals(saved, files())
        engine.stop()
        prepared.listFiles()!!.forEach { it.writeText("damaged") }
        ask(Mode.FIX)
        assertEquals(1, prepared.listFiles()!!.count { it.length() > 100 })
    }

    @Test fun `a real model fixes and polishes`() = withEngine { engine, model ->
        assumeTrue(model.length() > 1_000_000_000, "the model is too small")
        val fixed = engine.refine("i has went to office yesterday", Mode.FIX, model)
        val polished = engine.refine("kal meeting hai, sab log time pe aa jana", Mode.POLISH, model)
        println("FIX: $fixed\nPOLISH: $polished")
        assertContains(fixed, "went to")
        assertContains(polished.lowercase(), "tomorrow")
    }

    @Test fun `a model that cannot load is a clear failure`() = withEngine { engine, _ ->
        val e = assertFailsWith<MunshiException> { engine.refine("hello", Mode.FIX, File("missing.gguf")) }
        assertContains(e.message!!, "stopped before it was ready")
    }
}
