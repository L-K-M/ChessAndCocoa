// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.data

import ch.lkmc.chessandcocoa.coach.game.GameRecord
import ch.lkmc.chessandcocoa.coach.teach.ExperiencePreferences
import ch.lkmc.chessandcocoa.coach.teach.Practice
import ch.lkmc.chessandcocoa.coach.teach.PracticeCard
import kotlinx.serialization.json.Json

interface Storage {
    fun savedGames(): List<String>
    fun readGame(id: String): String?
    fun writeGame(id: String, contents: String): Boolean
    fun readPractice(): String?
    fun writePractice(contents: String): Boolean
    /** The positions that ship with the app. */
    fun readNewPositions(): String?
    var preferences: String?
}

private val json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    allowStructuredMapKeys = true
}

class GameStore(private val storage: Storage) {
    fun save(record: GameRecord) {
        check(storage.writeGame(record.gameId, json.encodeToString(GameRecord.serializer(), record)))
    }

    fun latestUnfinished(): GameRecord? = storage.savedGames().asSequence().mapNotNull { id ->
        val text = storage.readGame(id) ?: return@mapNotNull null
        runCatching {
            json.decodeFromString(GameRecord.serializer(), text).takeIf { it.gameId == id && it.outcome == null }
        }.getOrNull()
    }.firstOrNull()
}

class PracticeStore(private val storage: Storage) {
    fun load(): List<PracticeCard> = storage.readPractice()?.let(Practice::decode).orEmpty()

    fun save(cards: List<PracticeCard>) {
        check(storage.writePractice(Practice.encode(cards)))
    }
}

class PreferencesStore(private val storage: Storage) {
    fun load(): ExperiencePreferences = runCatching {
        json.decodeFromString(ExperiencePreferences.serializer(), storage.preferences ?: return ExperiencePreferences())
    }.getOrDefault(ExperiencePreferences())

    fun save(preferences: ExperiencePreferences) {
        storage.preferences = json.encodeToString(ExperiencePreferences.serializer(), preferences)
    }
}
