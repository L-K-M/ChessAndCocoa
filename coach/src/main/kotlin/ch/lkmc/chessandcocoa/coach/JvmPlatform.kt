// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.coach

import kotlinx.coroutines.Dispatchers

internal typealias ConcessionRandom = java.util.SplittableRandom
internal val ioDispatcher get() = Dispatchers.IO
