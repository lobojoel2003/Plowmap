package app.plowmap.driver.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.concurrent.thread

class PositionQueueTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun point(i: Int) = PositionPoint(
        lat = 42.65 + i * 1e-5,
        lon = -72.53,
        ts = "2026-12-16T07:31:%02dZ".format(i % 60),
        speedMps = 8.0,
        plowDown = i % 2 == 0,
    )

    private fun queueFile(): File = File(folder.root, "positions/truck-1.jsonl")

    @Test
    fun `points come out in order and stay until removed`() {
        val queue = PositionQueue(queueFile())
        repeat(5) { queue.append(point(it)) }
        assertEquals(5, queue.size())

        val batch = queue.peek(3)
        assertEquals(listOf(point(0), point(1), point(2)), batch.points)
        assertEquals(3, batch.lineCount)
        assertEquals(5, queue.size())

        queue.remove(batch.lineCount)
        assertEquals(2, queue.size())
        assertEquals(listOf(point(3), point(4)), queue.peek(10).points)
    }

    @Test
    fun `queue survives a restart`() {
        PositionQueue(queueFile()).apply { repeat(3) { append(point(it)) } }
        val reopened = PositionQueue(queueFile())
        assertEquals(3, reopened.size())
        assertEquals(point(0), reopened.peek(1).points.single())
    }

    @Test
    fun `damaged lines are skipped but counted so they are removed with their batch`() {
        val file = queueFile()
        val queue = PositionQueue(file)
        queue.append(point(0))
        file.appendText("{\"lat\": 42.6, \"lon\"\n")
        queue.append(point(2))

        val batch = queue.peek(10)
        assertEquals(listOf(point(0), point(2)), batch.points)
        assertEquals(3, batch.lineCount)
        queue.remove(batch.lineCount)
        assertEquals(0, queue.size())
        assertTrue(queue.peek(10).points.isEmpty())
    }

    @Test
    fun `empty or missing queue`() {
        val queue = PositionQueue(queueFile())
        assertEquals(0, queue.size())
        assertEquals(0, queue.peek(500).lineCount)
        queue.remove(10)
        assertEquals(0, queue.size())
    }

    @Test
    fun `appends from several threads are all kept`() {
        val queue = PositionQueue(queueFile())
        val threads = (0 until 4).map { t ->
            thread { repeat(50) { queue.append(point(t * 50 + it)) } }
        }
        threads.forEach { it.join() }
        assertEquals(200, queue.size())
        assertEquals(200, queue.peek(1000).points.size)
    }
}
