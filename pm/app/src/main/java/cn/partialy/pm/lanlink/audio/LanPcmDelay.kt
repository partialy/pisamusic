package cn.partialy.pm.lanlink.audio

import java.nio.ByteBuffer

/**
 * 本机 PCM 延迟线。容量始终按完整采样对齐，扩容只在队头补差额静音，
 * 缩容只跳过最老的差额，避免自适应缓冲变化时整段丢音或重放。
 */
internal class LanPcmDelay {
    private var bytes = ByteArray(0)
    private var head = 0
    val size get() = bytes.size

    fun resize(target: Int) {
        if (target == size) return
        val next = ByteArray(target)
        val keep = minOf(size, target)
        if (keep > 0) {
            val pos = (head + size - keep) % size
            val first = minOf(keep, size - pos)
            bytes.copyInto(next, target - keep, pos, pos + first)
            if (keep > first) bytes.copyInto(next, target - keep + first, 0, keep - first)
        }
        bytes = next
        head = 0
    }

    fun reset() {
        head = 0
        bytes.fill(0)
    }

    fun process(input: ByteBuffer, output: ByteBuffer) {
        if (size == 0) {
            output.put(input)
            return
        }
        while (input.hasRemaining()) {
            val count = minOf(input.remaining(), size - head)
            output.put(bytes, head, count)
            input.get(bytes, head, count)
            head += count
            if (head == size) head = 0
        }
    }

    fun drain(output: ByteBuffer) {
        if (size == 0) return
        output.put(bytes, head, size - head)
        if (head > 0) output.put(bytes, 0, head)
        resize(0)
    }
}
