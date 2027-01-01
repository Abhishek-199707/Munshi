import java.net.URI
import java.security.MessageDigest
import javax.inject.Inject

plugins { id("com.android.application") }

android {
    namespace = "app.munshi.android"
    compileSdk = 36
    defaultConfig {
        applicationId = "app.munshi.android"
        minSdk = 28
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        ndk { abiFilters += "arm64-v8a" }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    sourceSets["main"].jniLibs.srcDir("../vendor/engine")
    // The engine is a program that Android starts from a real file, so it has to be unpacked at installation.
    packaging { jniLibs { useLegacyPackaging = true } }
}

dependencies { implementation(project(":core")) }

/**
 * Fetches the llama.cpp runtime for Android into vendor/engine/: the same release as the other
 * platforms, checked against a fixed SHA-256.
 */
abstract class FetchEngine @Inject constructor(
    private val files: FileSystemOperations,
    private val archives: ArchiveOperations,
) : DefaultTask() {
    @get:Input abstract val release: Property<String>
    @get:Input abstract val sha256: Property<String>
    @get:OutputDirectory abstract val folder: DirectoryProperty

    @TaskAction fun fetch() {
        val name = "llama-${release.get()}-bin-android-arm64.tar.gz"
        // Kept, so that it is downloaded once.
        val archive = folder.get().asFile.resolveSibling(name)
        if (!archive.exists()) {
            val part = archive.resolveSibling("$name.part")
            URI("https://github.com/ggml-org/llama.cpp/releases/download/${release.get()}/$name").toURL().openStream()
                .use { input -> part.outputStream().use { input.copyTo(it) } }
            check(part.renameTo(archive)) { "Could not save $name" }
        }
        val hash = MessageDigest.getInstance("SHA-256")
        archive.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) { val n = input.read(buffer); if (n < 0) break; hash.update(buffer, 0, n) }
        }
        if (hash.digest().joinToString("") { "%02x".format(it) } != sha256.get()) {
            archive.delete()
            throw GradleException("Wrong checksum for $name. Run this again.")
        }
        files.sync {
            from(archives.tarTree(archives.gzip(archive)))
            into(folder.dir("arm64-v8a"))
            include("*/llama-server", "*/libllama-server-impl.so", "*/libllama-common.so", "*/libllama.so")
            include("*/libmtmd.so", "*/libggml.so", "*/libggml-base.so", "*/libggml-cpu-*.so")
            // Android only unpacks files that are named like a library.
            eachFile { path = if (this.name == "llama-server") "libllama-server.so" else this.name }
            includeEmptyDirs = false
        }
    }
}

val fetchEngine = tasks.register<FetchEngine>("fetchEngine") {
    release = "b13358"
    sha256 = "a781295f23307599bfe8d959ae3c39804cd41efc219114141deb647d94002636"
    folder = layout.projectDirectory.dir("../vendor/engine")
}
tasks.named("preBuild") { dependsOn(fetchEngine) }
