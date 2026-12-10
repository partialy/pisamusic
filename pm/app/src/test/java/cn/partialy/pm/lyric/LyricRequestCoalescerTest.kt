package cn.partialy.pm.lyric

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class LyricRequestCoalescerTest {
    @Test fun overlappingConsumersShareOnlyOneLoad() = runBlocking {
        val coalescer = LyricRequestCoalescer<String>()
        val gate = CompletableDeferred<Unit>()
        var loads = 0
        val owner = async(start = CoroutineStart.UNDISPATCHED) {
            coalescer.run("song") { loads++; gate.await(); "lyrics" }
        }
        val waiter = async(start = CoroutineStart.UNDISPATCHED) {
            coalescer.run("song") { loads++; "wrong" }
        }
        assertEquals(1, loads)
        gate.complete(Unit)
        assertEquals("lyrics", owner.await())
        assertEquals("lyrics", waiter.await())
        assertEquals("fresh", coalescer.run("song") { "fresh" })
    }

    @Test fun cancelledOwnerDoesNotCancelSurvivingConsumer() = runBlocking {
        val coalescer = LyricRequestCoalescer<String>()
        val gate = CompletableDeferred<Unit>()
        val owner = async(start = CoroutineStart.UNDISPATCHED) {
            coalescer.run("song") { gate.await(); "old" }
        }
        val waiter = async(start = CoroutineStart.UNDISPATCHED) {
            coalescer.run("song") { "new" }
        }
        owner.cancelAndJoin()
        assertEquals("new", waiter.await())
    }
}
