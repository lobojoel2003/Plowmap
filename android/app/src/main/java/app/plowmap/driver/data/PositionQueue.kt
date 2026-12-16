package app.plowmap.driver.data

import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * A persistent FIFO of GPS breadcrumbs: one JSON object per line in [file]. Points survive app
 * restarts and are removed only after the server accepted them. Safe to use from several threads.
 */
class PositionQueue(
    private val file: File,
    private val json: Json = PlowmapJson,
) {
    /** The oldest queued points plus how many lines they span (unreadable lines included). */
    data class Batch(val points: List<PositionPoint>, val lineCount: Int)

    private val lock = Any()
    private var cachedSize = -1

    fun append(point: PositionPoint) {
        val line = json.encodeToString(PositionPoint.serializer(), point)
        synchronized(lock) {
            file.parentFile?.mkdirs()
            FileOutputStream(file, true).bufferedWriter().use { writer ->
                writer.write(line)
                writer.write("\n")
            }
            if (cachedSize >= 0) cachedSize++
        }
    }

    /** Reads up to [max] of the oldest points without removing them. */
    fun peek(max: Int): Batch = synchronized(lock) {
        if (!file.isFile || max <= 0) return Batch(emptyList(), 0)
        val points = ArrayList<PositionPoint>()
        var lines = 0
        file.bufferedReader().use { reader ->
            while (points.size < max) {
                val line = reader.readLine() ?: break
                lines++
                parse(line)?.let(points::add)
            }
        }
        Batch(points, lines)
    }

    /** Removes the first [lineCount] lines, i.e. a batch returned by [peek] that was delivered. */
    fun remove(lineCount: Int) {
        if (lineCount <= 0) return
        synchronized(lock) {
            if (!file.isFile) return
            val tmp = File(file.parentFile, "${file.name}.tmp")
            var kept = 0
            file.bufferedReader().use { reader ->
                tmp.bufferedWriter().use { writer ->
                    var index = 0
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (index++ < lineCount) continue
                        writer.write(line)
                        writer.write("\n")
                        kept++
                    }
                }
            }
            if (!tmp.renameTo(file)) {
                file.delete()
                if (!tmp.renameTo(file)) throw IOException("Could not replace ${file.name}")
            }
            cachedSize = kept
        }
    }

    /** Number of queued lines. */
    fun size(): Int = synchronized(lock) {
        if (cachedSize < 0) {
            cachedSize = if (file.isFile) file.bufferedReader().use { reader -> reader.lineSequence().count() } else 0
        }
        cachedSize
    }

    private fun parse(line: String): PositionPoint? {
        if (line.isBlank()) return null
        return try {
            json.decodeFromString(PositionPoint.serializer(), line)
        } catch (e: IllegalArgumentException) {
            // A line cut short by a crash or power loss; it is dropped with its batch.
            null
        }
    }
}
