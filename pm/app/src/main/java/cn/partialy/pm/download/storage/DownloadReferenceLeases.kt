package cn.partialy.pm.download.storage

import android.content.Context
import java.io.Closeable
import java.io.File

/**
 * Leases cover real references and proven physical aliases. No JVM monitor is
 * held across I/O or coroutine suspension. Playback may share a read lease.
 */
object DownloadReferenceLeases {
    private val gate = Any()
    private val readers = mutableMapOf<String, Int>()
    private val writers = hashSetOf<String>()

    fun keys(context: Context, reference: String): Set<String> = buildSet {
        add(DownloadReadAccess.referenceKey(context, reference))
        DownloadReadAccess.physicalKey(context, reference)?.let(::add)
    }

    fun read(context: Context, reference: String): Closeable? {
        val keys = keys(context, reference)
        return synchronized(gate) {
            if (keys.any { it in writers }) return@synchronized null
            keys.forEach { readers[it] = (readers[it] ?: 0) + 1 }
            Lease(keys, false)
        }
    }

    fun exclusive(context: Context, references: Collection<String>): Closeable? {
        val keys = references.flatMap { keys(context, it) }.toSet()
        return synchronized(gate) {
            if (keys.any { it in writers || (readers[it] ?: 0) > 0 }) return@synchronized null
            writers += keys
            Lease(keys, true)
        }
    }

    fun overlaps(context: Context, first: String, second: String): Boolean =
        keys(context, first).any { it in keys(context, second) }

    private class Lease(private val keys: Set<String>, private val write: Boolean) : Closeable {
        private var closed = false
        override fun close() = synchronized(gate) {
            if (closed) return@synchronized
            closed = true
            keys.forEach {
                if (write) writers.remove(it)
                else {
                    val remaining = (readers[it] ?: 1) - 1
                    if (remaining <= 0) readers.remove(it) else readers[it] = remaining
                }
            }
        }
    }
}
