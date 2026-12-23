// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.data

import androidx.core.util.AtomicFile
import ch.lkmc.chessandcocoa.coach.teach.Practice
import ch.lkmc.chessandcocoa.coach.teach.PracticeCard
import java.io.File

/** The positions kept for practice, in one small document written atomically. One caller at a time, as [AtomicFile] demands. */
class PracticeStore(private val file: File) {

    fun load(): List<PracticeCard> {
        if (!file.exists()) return emptyList()
        return runCatching { Practice.decode(AtomicFile(file).readFully().toString(Charsets.UTF_8)) }.getOrDefault(emptyList())
    }

    fun save(cards: List<PracticeCard>) {
        val target = AtomicFile(file)
        val stream = target.startWrite()
        try {
            stream.write(Practice.encode(cards).toByteArray(Charsets.UTF_8))
            target.finishWrite(stream)
        } catch (failure: Exception) {
            target.failWrite(stream)
            throw failure
        }
    }
}
