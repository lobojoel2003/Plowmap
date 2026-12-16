package app.plowmap.driver.data

import java.io.File
import java.io.IOException

/** Text saved earlier, with the time it was saved. */
data class CachedText(val text: String, val savedAtMillis: Long)

/**
 * Keeps the last route and street map on disk so the app still works when a storm takes out
 * cell coverage. Files are replaced atomically.
 */
class RouteCache(private val dir: File) {

    fun saveRoute(truckId: Long, json: String) = write(routeFile(truckId), json)

    fun loadRoute(truckId: Long): CachedText? = read(routeFile(truckId))

    fun saveStreets(geoJson: String) = write(streetsFile(), geoJson)

    fun loadStreets(): CachedText? = read(streetsFile())

    private fun routeFile(truckId: Long) = File(dir, "route-$truckId.json")

    private fun streetsFile() = File(dir, "streets.geojson")

    private fun write(file: File, text: String) {
        try {
            dir.mkdirs()
            val tmp = File(dir, "${file.name}.tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(file)) {
                file.delete()
                if (!tmp.renameTo(file)) throw IOException("Could not replace ${file.name}")
            }
        } catch (e: IOException) {
            // A full or read-only disk must not break navigation; the cache is best effort.
        }
    }

    private fun read(file: File): CachedText? = try {
        if (file.isFile) CachedText(file.readText(), file.lastModified()) else null
    } catch (e: IOException) {
        null
    }
}
