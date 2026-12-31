package com.filelink.app

/** The speed right now: the bytes of the last five seconds, not an average since the start (the same rule as on the website, speedMeter.ts). */
class SpeedMeter(private val window: Long = 5000) {
    private val seen = ArrayDeque<Pair<Long, Long>>() // when, bytes

    @Synchronized fun add(bytes: Long, at: Long) {
        val last = seen.lastOrNull()
        if (last != null) { if (bytes < last.second) seen.clear() else if (bytes == last.second) return }
        seen.addLast(at to bytes)
        while (seen.size > 2 && seen[1].first <= at - window) seen.removeFirst()
    }

    /** Bytes in a second; 0 when nothing moves any more. */
    @Synchronized fun now(at: Long): Long {
        if (seen.size < 2) return 0
        val last = seen.last(); val before = seen[seen.size - 2]
        val quiet = at - last.first
        val patience = maxOf(window, (1.5 * (last.first - before.first)).toLong())
        if (quiet > patience * 2) return 0
        val from = seen.firstOrNull { it !== last && it.first >= last.first - window } ?: before
        val until = if (quiet > patience) at else last.first
        return ((last.second - from.second) * 1000 / maxOf(250, until - from.first)).coerceAtLeast(0)
    }
}

/**
 * The phone's network buffer can take several megabytes at once, so a slow upload looked finished long before it was. With a small
 * buffer the number on the screen is what has really left the phone. A fast line gets a big buffer again, or it would be slowed down.
 */
internal class SmallBuffer(private val inner: javax.net.ssl.SSLSocketFactory) : javax.net.ssl.SSLSocketFactory() {
    @Volatile private var socket: java.net.Socket? = null
    private var size = 128 * 1024
    private fun keep(s: java.net.Socket): java.net.Socket { socket = s; runCatching { s.sendBufferSize = size }; return s }
    fun speed(bytesPerSecond: Long) {
        val want = when { bytesPerSecond > 3_000_000 -> 4 shl 20; bytesPerSecond > 700_000 -> 1 shl 20; else -> return }
        if (want > size) { size = want; runCatching { socket?.sendBufferSize = want } }
    }
    override fun getDefaultCipherSuites(): Array<String> = inner.defaultCipherSuites
    override fun getSupportedCipherSuites(): Array<String> = inner.supportedCipherSuites
    override fun createSocket(s: java.net.Socket, host: String, port: Int, autoClose: Boolean): java.net.Socket { keep(s); return inner.createSocket(s, host, port, autoClose) }
    override fun createSocket(host: String, port: Int): java.net.Socket = keep(inner.createSocket(host, port))
    override fun createSocket(host: String, port: Int, localHost: java.net.InetAddress, localPort: Int): java.net.Socket = keep(inner.createSocket(host, port, localHost, localPort))
    override fun createSocket(host: java.net.InetAddress, port: Int): java.net.Socket = keep(inner.createSocket(host, port))
    override fun createSocket(address: java.net.InetAddress, port: Int, localAddress: java.net.InetAddress, localPort: Int): java.net.Socket = keep(inner.createSocket(address, port, localAddress, localPort))
}
