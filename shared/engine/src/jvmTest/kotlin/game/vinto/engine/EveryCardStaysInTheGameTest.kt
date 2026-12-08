package game.vinto.engine

import game.vinto.shapes.GameRecording
import game.vinto.shapes.Rank
import game.vinto.shapes.VintoJson
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The same fifty-four cards are in the game after every move of every recorded game.
 *
 * The owner's question, 2026-12-07, about a game that ended with fifty-three: *"We must always have
 * same number across all games right?"* The corpus cannot answer it by its hashes, which say only
 * that the engine does what was recorded: one recording had lost a card, and replayed perfectly.
 *
 * JVM-only because it reads the corpus from disk. `SelfPlayGateDeepTest` asks the same of games the
 * bots play now.
 */
class EveryCardStaysInTheGameTest {

    private val recordings: List<Pair<String, GameRecording>> =
        File(System.getProperty("vinto.fixtures") ?: "../../fixtures", "recordings")
            .listFiles { file -> file.extension == "json" }
            ?.sortedBy { it.name }
            ?.map { it.name to VintoJson.decodeFromString(GameRecording.serializer(), it.readText()) }
            ?: emptyList()

    /** Four of each rank and two Jokers. */
    private val theDeck: Map<Rank, Int> = Rank.entries.associateWith { if (it == Rank.JOKER) 2 else 4 }

    @Test
    fun noMoveOfARecordedGameMakesOrLosesACard() {
        assertTrue(recordings.size >= 50, "found ${recordings.size} recordings")
        assertEquals(54, theDeck.values.sum())

        assertEquals(emptyList(), recordings.mapNotNull { (name, recording) -> firstFault(name, recording) })
    }

    private fun firstFault(name: String, recording: GameRecording): String? {
        var state = recording.initialState
        if (everyCardByRank(state) != theDeck) return "$name: the deal is not the deck"

        recording.actions.forEachIndexed { index, entry ->
            state = (GameEngine.reduce(state, entry.action) as? ReduceResult.Success)?.state
                ?: return "$name: action $index (${entry.action.type}) was refused"
            val held = everyCardByRank(state)
            if (held != theDeck) {
                val wrong = theDeck.keys.filter { held[it] != theDeck[it] }
                    .joinToString { "${it.serialName} ${held[it] ?: 0} of ${theDeck[it]}" }
                return "$name: after action $index (${entry.action.type}), $wrong"
            }
        }
        return null
    }
}
