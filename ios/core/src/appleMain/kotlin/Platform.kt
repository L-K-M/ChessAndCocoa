// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.coach

import kotlinx.coroutines.Dispatchers

internal val ioDispatcher get() = Dispatchers.Default

/** SplitMix with the same seed increment, high-word mixer and rejection rule
 * as SplittableRandom.nextInt(bound), for reproducible concession choices. */
internal class ConcessionRandom(private var seed: Long) {
    private fun next(): Int {
        seed += 0x9e3779b97f4a7c15uL.toLong()
        val z = (seed xor (seed ushr 33)) * 0x62a9d9ed799705f5L
        return (((z xor (z ushr 28)) * 0xcb24d0a5c88c35b3uL.toLong()) ushr 32).toInt()
    }

    fun nextInt(bound: Int): Int {
        require(bound > 0)
        val mask = bound - 1
        if (bound and mask == 0) return next() and mask
        while (true) {
            val bits = next() ushr 1
            val result = bits % bound
            if (bits + mask - result >= 0) return result
        }
    }
}
