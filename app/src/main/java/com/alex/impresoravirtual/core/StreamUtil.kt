package com.alex.impresoravirtual.core

import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.LinkedBlockingQueue

/**
 * Entrada que se alimenta desde otro hilo (por ejemplo las escrituras BLE): [push] mete bytes y [read] los entrega,
 * bloqueando hasta que lleguen. [finish] marca el final (-1). Kotlin puro.
 */
class QueueInputStream : InputStream() {
    private val queue = LinkedBlockingQueue<ByteArray>()
    private val eof = ByteArray(0)
    private var current: ByteArray? = null
    private var pos = 0
    private var ended = false
    @Volatile private var finished = false

    fun push(bytes: ByteArray) { if (!finished && bytes.isNotEmpty()) queue.put(bytes.copyOf()) }
    fun finish() { if (!finished) { finished = true; queue.put(eof) } }

    private fun fill(): Boolean {
        if (ended) return false
        while (current == null || pos >= current!!.size) {
            val next = try { queue.take() } catch (_: InterruptedException) { ended = true; return false }
            if (next === eof) { ended = true; return false }
            current = next; pos = 0
        }
        return true
    }

    override fun read(): Int = if (fill()) current!![pos++].toInt() and 0xFF else -1

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (!fill()) return -1
        val n = minOf(len, current!!.size - pos)
        System.arraycopy(current!!, pos, b, off, n); pos += n
        return n
    }
}

/** Salida que parte lo escrito en trozos de como máximo [maxChunk] bytes (el MTU del enlace menos 3, en BLE). */
class ChunkedOutputStream(private val maxChunk: () -> Int, private val send: (ByteArray) -> Unit) : OutputStream() {
    override fun write(b: Int) { send(byteArrayOf(b.toByte())) }
    override fun write(b: ByteArray, off: Int, len: Int) {
        val size = maxChunk().coerceAtLeast(1)
        var i = off
        while (i < off + len) { val n = minOf(size, off + len - i); send(b.copyOfRange(i, i + n)); i += n }
    }
}
