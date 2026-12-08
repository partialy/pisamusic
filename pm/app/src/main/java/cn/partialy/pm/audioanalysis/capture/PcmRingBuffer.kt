package cn.partialy.pm.audioanalysis.capture

import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicLong

/** SPSC queue. Only the producer writes slots; the consumer owns a slot until its callback returns. */
internal class PcmRingBuffer(private val capacity: Int = 64, blockBytes: Int = 8192) {
    init { require(capacity > 1 && blockBytes >= 32) }
    internal class Block(size: Int) {
        val bytes = ByteArray(size)
        var length = 0
        var ptsUs = 0L
        var generation = 0L
        var sequence = 0L
        var format = PcmFormat(0, 0, 0)
    }
    private val slots = Array(capacity) { Block(blockBytes) }
    private val write = AtomicLong()
    private val read = AtomicLong()
    private val dropped = AtomicLong()
    private val captured = AtomicLong()
    val capturedFrames: Long get() = captured.get()
    private var sequence = 0L
    val droppedFrames: Long get() = dropped.get()
    val usage: Int get() = (write.get() - read.get()).coerceIn(0L, capacity.toLong()).toInt()

    /** Caller owns source view; original Media3 buffer is never changed. */
    fun offer(source: ByteBuffer, format: PcmFormat, startPtsUs: Long, generation: Long) {
        val frameBytes = format.frameBytes
        if (!format.supported || source.remaining() % frameBytes != 0) return
        var frames = 0L
        while (source.hasRemaining()) {
            val w = write.get()
            if (w - read.get() >= capacity) {
                dropped.addAndGet(source.remaining().toLong() / frameBytes)
                sequence++
                return
            }
            val slot = slots[(w % capacity).toInt()]
            val count = minOf(source.remaining(), slot.bytes.size / frameBytes * frameBytes)
            if (count <= 0) return
            source.get(slot.bytes, 0, count)
            slot.length = count
            slot.format = format
            slot.ptsUs = startPtsUs + frames * 1_000_000L / format.sampleRate
            slot.generation = generation
            slot.sequence = sequence++
            frames += count / frameBytes
            captured.addAndGet((count / frameBytes).toLong())
            write.lazySet(w + 1)
        }
    }

    fun poll(consume: (Block) -> Unit): Boolean {
        val r = read.get()
        if (r >= write.get()) return false
        try { consume(slots[(r % capacity).toInt()]) }
        finally { read.lazySet(r + 1) }
        return true
    }
}
