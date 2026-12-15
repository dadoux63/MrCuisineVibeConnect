package app.toque.core

import app.toque.core.machine.MachineLoop
import app.toque.core.machine.Transport
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A loop being shut down must not open a new link: a tick already due when the shutdown task ends used to reopen
 * the transport, which nobody closed again (e.g. a serial bridge left reading the port next to the stock
 * app after switching back to Demo).
 */
class MachineLoopShutdownTest {
    private class Link : Transport {
        override val name = "link"
        val closed = AtomicBoolean(false)
        private val done = CountDownLatch(1)
        override fun open() {}
        override fun write(frame: ByteArray) {}
        override fun read(buffer: ByteArray): Int {
            done.await()
            return -1
        }
        override fun close() {
            closed.set(true)
            done.countDown()
        }
    }

    @Test
    fun noLinkIsLeftOpenAfterShutdown() {
        repeat(20) {
            val links = CopyOnWriteArrayList<Link>()
            val loop = MachineLoop(transportFactory = { Link().also { links += it } }, periodMs = 1)
            loop.start()
            // Wait for the first link, then make the loop see no link: the next tick wants to reopen one.
            val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
            while (links.isEmpty() && System.nanoTime() < until) Thread.sleep(1)
            loop.shutdown()
            Thread.sleep(50)
            val open = links.count { !it.closed.get() }
            assertEquals("links left open after shutdown (of ${links.size})", 0, open)
        }
    }
}
