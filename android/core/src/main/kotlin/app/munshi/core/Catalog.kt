// Model catalogue and device-fit rules: core/README.md, "Model catalogue". Mirrors
// Sources/MunshiCore/Catalog.swift.
package app.munshi.core

import java.net.URI
import org.json.JSONObject

data class CatalogModel(
    val id: String,
    val name: String,
    val file: String,
    val url: String,
    val sha256: String,
    val sizeBytes: Long,
    val minRamGB: Int,
    val recommendedRamGB: Int,
)

object Catalog {
    fun parse(json: String): List<CatalogModel> = try {
        val models = JSONObject(json).getJSONArray("models")
        List(models.length()) { entry(models.getJSONObject(it)) }
    } catch (_: Exception) {
        throw MunshiException("The model catalogue is missing or invalid.")
    }

    private fun entry(d: JSONObject): CatalogModel {
        fun text(key: String, allowEmpty: Boolean = false): String =
            (d.get(key) as String).also { require(allowEmpty || it.isNotEmpty()) }
        fun number(key: String): Long = (d.get(key) as Number).toLong().also { require(it >= 0) }

        val file = text("file")
        require('/' !in file && '\\' !in file && ".." !in file)
        val url = URI(text("url"))
        val scheme = url.scheme.lowercase()
        require(scheme == "https" || (scheme == "http" && url.host in setOf("127.0.0.1", "localhost", "[::1]")))
        require(!url.host.isNullOrEmpty())
        return CatalogModel(
            id = text("id"),
            name = text("name", allowEmpty = true),
            file = file,
            url = url.toString(),
            sha256 = text("sha256", allowEmpty = true),
            sizeBytes = number("size_bytes"),
            minRamGB = number("min_ram_gb").toInt(),
            recommendedRamGB = number("recommended_ram_gb").toInt(),
        )
    }

    /** The highest `recommended_ram_gb` that fits, else the fitting model with the lowest `min_ram_gb`. */
    fun recommended(models: List<CatalogModel>, ram: Int): CatalogModel? {
        val fitting = models.filter { it.minRamGB <= ram }
        // Both keep the earlier entry on a tie.
        return fitting.filter { it.recommendedRamGB <= ram }.maxByOrNull { it.recommendedRamGB }
            ?: fitting.minByOrNull { it.minRamGB }
    }

    /** The user's pick if installed, else the recommended model if installed, else the first installed one. */
    fun inUse(models: List<CatalogModel>, ram: Int, pick: String?, isInstalled: (CatalogModel) -> Boolean): CatalogModel? =
        models.firstOrNull { it.id == pick && isInstalled(it) }
            ?: recommended(models, ram)?.takeIf(isInstalled)
            ?: models.firstOrNull(isInstalled)
}
