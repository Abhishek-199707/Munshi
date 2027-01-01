// What the screens share: the models on this phone, the engine and the download.
package app.munshi.android

import android.app.ActivityManager
import android.app.Application
import android.os.Handler
import android.os.Looper
import android.util.Log
import app.munshi.core.Catalog
import app.munshi.core.CatalogModel
import app.munshi.core.Engine
import app.munshi.core.fastCores
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.ceil

class MunshiApp : Application() {
    val main = Handler(Looper.getMainLooper())
    /** One text at a time. */
    val worker = Executors.newSingleThreadExecutor()

    val models: List<CatalogModel> by lazy {
        Catalog.parse(assets.open("catalog.json").use { it.readBytes().toString(Charsets.UTF_8) })
    }

    // Private to Munshi, and left out of backups.
    val modelsFolder: File by lazy { File(noBackupFilesDir, "models") }

    private val settings by lazy { getSharedPreferences("settings", MODE_PRIVATE) }

    var pick: String?
        get() = settings.getString("model", null)
        set(id) = settings.edit().putString("model", id).apply()

    /** Rounded up: Android keeps some for itself, so an 8 GB phone reports about 7.5. */
    val ramGB: Int by lazy {
        val memory = ActivityManager.MemoryInfo()
        getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
        ceil(memory.totalMem / (1L shl 30).toDouble()).toInt()
    }

    fun fileOf(model: CatalogModel) = File(modelsFolder, model.file)
    fun isInstalled(model: CatalogModel): Boolean = fileOf(model).length() == model.sizeBytes
    fun modelInUse(): CatalogModel? = Catalog.inUse(models, ramGB, pick, ::isInstalled)

    val engine: Engine by lazy {
        val libraries = File(applicationInfo.nativeLibraryDir)
        Engine(File(libraries, "libllama-server.so"), libraries, File(cacheDir, "prepared"), fastCores(), log = { Log.i("Munshi", it) })
    }

    // A loaded model takes gigabytes, so it only stays for a while in case another text follows.
    private val stopEngine = Runnable { worker.execute { engine.stop() } }

    fun keepEngine() = main.removeCallbacks(stopEngine)

    fun releaseEngine() {
        keepEngine()
        main.postDelayed(stopEngine, KEEP_ENGINE_MS)
    }

    // MARK: Download. Only the main thread changes these.

    class Download(val model: CatalogModel) {
        @Volatile var received = 0L
        @Volatile var cancelled = false
    }

    var download: Download? = null
    var downloadError: String? = null

    private companion object {
        const val KEEP_ENGINE_MS = 120_000L
    }
}
