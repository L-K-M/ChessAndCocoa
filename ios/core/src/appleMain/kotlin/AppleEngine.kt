// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.engine

/** The pipe is polled directly on the analyst's worker. No second reader. */
interface UciTransport {
    fun send(line: String)
    /** Empty on timeout, null on EOF. */
    fun receive(millis: Long): String?
}

internal class UciInbox(private val transport: UciTransport) {
    var closed = false
        private set

    fun poll(millis: Long): String? {
        val line = transport.receive(millis)
        if (line == null) closed = true
        return line?.takeIf { it.isNotEmpty() }
    }

    fun close() {
        closed = true
        transport.send("quit")
    }
}
