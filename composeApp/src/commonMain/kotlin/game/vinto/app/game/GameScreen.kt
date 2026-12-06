package game.vinto.app.game

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import game.vinto.app.CountRefusals
import game.vinto.app.LocalCounting
import game.vinto.app.LocalVault
import game.vinto.app.TextMark
import game.vinto.app.art.Res
import game.vinto.app.art.report_subject
import game.vinto.app.art.score_versus
import game.vinto.app.art.table_round_coalition_lost
import game.vinto.app.art.table_round_coalition_won
import game.vinto.app.art.table_round_points_they_called
import game.vinto.app.art.table_round_points_you_called
import game.vinto.app.art.table_round_you_lost
import game.vinto.app.art.table_round_you_won
import game.vinto.app.art.table_see_score
import game.vinto.app.counted
import game.vinto.app.drawBurst
import game.vinto.app.drawFrown
import game.vinto.app.elapsedMs
import game.vinto.app.theme.ButtonTone
import game.vinto.app.theme.GameButton
import game.vinto.app.theme.LocalSheetSpan
import game.vinto.app.theme.LocalSounds
import game.vinto.app.theme.Rail
import game.vinto.app.theme.Sfx
import game.vinto.app.theme.SheetSpan
import game.vinto.client.LocalGame
import game.vinto.client.Pace
import game.vinto.client.Question
import game.vinto.client.RoundResult
import game.vinto.client.RoundVerdict
import game.vinto.client.dealScenes
import game.vinto.client.loadStats
import game.vinto.client.plus
import game.vinto.client.saveStats
import game.vinto.client.totals
import game.vinto.client.verdictFor
import game.vinto.protocol.AnalyticsEvent
import game.vinto.shapes.GamePhase
import org.jetbrains.compose.resources.stringResource

private val Pad = 12.dp

/**
 * The table's own way back to the menu.
 *
 * On every platform, Android included. It was hidden there on the grounds that the back gesture
 * already does this — which is true and is not the point: a gesture is invisible, and a player
 * looking for the way out of a round looks at the screen. An exit nobody can see is an exit for
 * the people who already knew.
 *
 * Leaving is a pause rather than a forfeit: the round is saved on every move, so
 * `LocalGame.resume` picks it up where it stood.
 */
private fun wayOut(onQuit: () -> Unit): () -> Unit = onQuit

/**
 * Tells [onSpan] where a sheet over [layout]'s table rises ([TableLayout.feltSpan]), after each
 * composition: over the felt wherever the table laid it, which on its side is the other end of the
 * rail where the language reads right to left.
 */
@Composable
internal fun TellTheSheet(layout: TableLayout, onSpan: (SheetSpan?) -> Unit) {
    val span = layout.feltSpan(LocalLayoutDirection.current)
    SideEffect { onSpan(span) }
}

/**
 * A game: rounds, one after another, with the score carried between them.
 *
 * The table is one round. What makes it a game is what happens when a round ends — the hands
 * go face-up, the points are banked, and the player decides whether to deal again. Online
 * that decision belongs to the room and its thirty-minute clock; locally there is nobody to
 * keep waiting, so it belongs to the player.
 */
@Composable
fun GameScreen(
    game: LocalGame,
    pace: Pace,
    onSettings: () -> Unit,
    onQuit: () -> Unit,
    opening: Question = Question.None,
) {
    val countRound = rememberRoundCount(game)

    // Keyed on the round, so dealing the next one rebuilds the table rather than trying to
    // reconcile the old one against a fresh deal.
    val round = game.round
    val session = game.session
    val holder = rememberHolder(session, opening)
    val act = rememberActor(holder, onEachMove = game::save, rehearseFor = opening)
    val log by session.log.collectAsState()

    // A refused move is a defect wherever it happens; the surface says which table it was.
    CountRefusals(holder.refusal)

    val help = remember { HelpState() }
    // Open already if this screen arrived at a round that is ALREADY over — see [scoreOpensItself].
    var scoreOpen by remember(round) { mutableStateOf(game.result != null) }
    val reportSubject = stringResource(Res.string.report_subject)
    var reported by remember { mutableStateOf(false) }

    // `LocalClipboardManager` is deprecated in favour of `LocalClipboard`, and the
    // replacement is still not usable from common code in Compose Multiplatform 1.12:
    // `Clipboard.setClipEntry` takes a `ClipEntry`, and the only way to build one from a
    // string is `ClipEntry.withPlainText`, which is declared **per platform** rather than in
    // commonMain. Checked rather than assumed — a one-line probe calling it from commonMain
    // compiles for wasmJs and fails for the JVM with "Unresolved reference". So migrating
    // still means an `expect`/`actual` per platform, which is the four hand-written
    // implementations `Share.kt` deliberately does not have, "for a job the framework has
    // already done".
    //
    // Suppressed rather than left warning, because a warning nobody can act on is noise that
    // hides the ones somebody can. Delete the suppression the day `withPlainText` reaches
    // commonMain; the probe above is how to check.
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current

    // Where the score sheet rises: over the felt of a table on its side ([SheetSpan]).
    var sheetSpan by remember { mutableStateOf<SheetSpan?>(null) }
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        // Decided once, from the screen. Everything about how large a card is drawn — on the
        // table and in flight — comes from here, so the two cannot disagree and neither can
        // change while a round is being played. The shape of the screen picks the
        // arrangement too: a rotation is the one thing that re-decides it mid-round.
        val layout = TableLayout.forScreen(maxWidth, maxHeight, LocalChrome.current)
        TellTheSheet(layout) { sheetSpan = it }

        // The opening deal, played once per fresh deal: read before the effect that marks it
        // shown, and remembered per round so a rebuilt screen — a rotation — does not deal
        // the same cards twice.
        val opening = remember(round) {
            if (game.freshlyDealt) dealScenes(session.view.value) else emptyList()
        }
        LaunchedEffect(round) { game.dealShown() }

        CardStage(
            frames = holder.frames,
            live = holder.current,
            sizes = layout.sizes,
            pace = pace.scale,
            opening = opening,
            recent = log,
        ) { shown, told ->
            // Read once and handed to both the screen and the router: which table this is
            // decides what a touch on a card means (design D2), and the two must not be
            // deciding it from different values a frame apart.
            val stage = LocalStage.current
            val table = holder.tableAsShown(shown, drawn = stage.drawn, rehearsing = stage.rehearsing)
            Column(modifier = Modifier.fillMaxSize()) {
                TableScreen(
                    // `shown` rather than the live view: while the bots' moves are being played
                    // out this is the table as it was after the move currently on screen, and it
                    // catches up the moment there is nothing left to animate.
                    state = TableState(
                        view = shown,
                        table = table,
                        refusal = holder.refusal,
                        // Solo has no wire, so `sending` stays false and the rail says nothing
                        // about one — but the press is just as unavailable while the engine and
                        // the bots work through it, and that is what `busy` says.
                        busy = holder.sending,
                        recent = told,
                        round = round,
                    ),
                    layout = layout,
                    onMove = act.routed(table),
                    onHelp = help::show,
                    onSettings = onSettings,
                    // The whole game, in the format the replay harness already reads. A bug
                    // report for a card game is worth what it is reproducible for, and "the bots
                    // got stuck" is worth nothing — this is the seed, every action in order, and
                    // a hash after each one, so the exact deal can be played back and the first
                    // action that disagrees is the bug's address.
                    modifier = Modifier.weight(1f),
                    onLeave = wayOut(onQuit),
                )

                // On the shown table, not the live one: the round is over when the player has
                // seen it end, which is a second or two after the engine says so.
                if (shown.phase == GamePhase.SCORING) {
                    val result = game.result
                    RoundOver(
                        verdict = result?.let { verdictFor(it, session.playerId) },
                        caller = result?.let { calledBy(it, session.playerId) },
                        onSee = { scoreOpen = true },
                    )
                }
            }
        }
    }

    HelpSheet(
        open = help.open,
        now = holder.table.help,
        left = holder.current.drawPileSize,
        focus = help.focus,
        onDismiss = help::dismiss,
    )

    if (scoreOpen) {
        CompositionLocalProvider(LocalSheetSpan provides sheetSpan) {
            SoloScore(
                game = game,
                round = round,
                countRound = countRound,
                onNextRound = {
                    scoreOpen = false
                    game.nextRound()
                },
                onQuit = {
                    scoreOpen = false
                    onQuit()
                },
            )
        }
    }
}

/**
 * The score sheet, once the round has one and the player has asked to see it.
 *
 * The caller tests `scoreOpen` first, and deliberately not `game.result?.takeIf { scoreOpen }`.
 *
 * `LocalGame.result` is a plain getter over the session, not snapshot state, so reading it
 * subscribes to nothing. With the null-check first the `takeIf` short-circuits for as long
 * as the round is unfinished — which is nearly all of it — and `scoreOpen` is never read
 * at all, so this scope never subscribes to it either. Pressing "See the score" then set a
 * flag nobody was watching and drew nothing.
 *
 * What hid it is that the table is usually still animating when the round ends: the next
 * frame recomposes this for its own reasons, finds both conditions true, and the sheet
 * appears a beat late looking like pacing. On a table that has stopped — every card
 * landed, nothing queued — there is no next frame, and the button is simply dead.
 */

/**
 * Why `scoreOpen` starts open on an already-finished round.
 *
 * In normal play it is always false at first composition — the round is in progress — and
 * `remember(round)` does not re-run when it ends, so the player still presses "See the score" and
 * nothing about that changes.
 *
 * The case it does change is a screen that ARRIVES at a finished round: resuming one, or an app
 * told to open on one (`FirstScreen.Table`). Hiding the result behind a button there
 * is asking somebody to press for the only thing the screen has to say.
 */
@Composable
private fun SoloScore(
    game: LocalGame,
    round: Int,
    countRound: (Boolean) -> Unit,
    onNextRound: () -> Unit,
    onQuit: () -> Unit,
) {
    game.result?.let { result ->
        countRound(true)
        RecordRound(result, game.playerId)
        StandingsSheet(
            // Composed only once there is a result to show, so it is showing whenever it
            // exists. `VintoSheet` animates from first composition, so this still rises.
            open = true,
            round = round,
            you = game.playerId,
            result = result,
            standings = game.standings,
            onNextRound = onNextRound,
            onQuit = onQuit,
        )
    }
}

// `DeckExplained` stood here: a dialog saying what the deck count meant, written when that count
// was a chip in the header. The chip came out at 41f9aa1 and took with it the only thing that
// could open the dialog — `deckOpen` was set to false in two places and to true in none — so what
// was left was a dialog no player could reach. The answer lives in `HelpSheet` now, reached by
// pressing the pile itself, which is where somebody with the question is already looking.

private val DialogGap = 6.dp

/**
 * The round is over: **who won, what it paid**, and the score one tap away.
 *
 * A button rather than the sheet opening itself, because the moment a round ends is the one
 * moment a player wants to look at the table — every hand is turned over, including the ones
 * they spent the round guessing at.
 *
 * Which is exactly why the answer has to be *here*. This strip was a chime and the button, so
 * a round ended saying nothing at all and the only way to learn who had won was to leave the
 * table you had just been given and read a column of +3 and −1 (reported from a phone). The
 * fact comes first now, then what each side takes, and the numbers are still one tap behind.
 *
 * **The sign is the side's, not the seat's.** A coalition member who finished nowhere near the
 * best hand still won when the coalition beat the call, and gets the fireworks for it — that
 * is what being in a coalition means, and `verdictFor` is where it is decided.
 *
 * **And the words are the side's too.** A member who held 5, level with the caller's 5, read "You
 * won this round" while a teammate's 1 had won it, and took it for a tie scored as a win ("Can we
 * use word Coalition instead of you?", the owner, 2026-12-06): a member is told what the
 * coalition did, the caller what they did, and both are shown the two hands that decided it.
 */
@Composable
internal fun RoundOver(verdict: RoundVerdict?, caller: String?, onSee: () -> Unit) {
    // The round's one chime, fired when the player is *shown* the end — this strip appears
    // on the shown table, a beat after the engine finished — and once, because this
    // composable exists exactly once per round's ending.
    val sounds = LocalSounds.current
    LaunchedEffect(Unit) { sounds.play(Sfx.CHIME) }

    Surface(modifier = Modifier.fillMaxWidth(), color = Rail.fill) {
        Column(
            modifier = Modifier.padding(Pad).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            verdict?.let { Won(it, caller) }

            // A button, not a bar: full width on a phone, capped and centred on a desktop,
            // where a strip-spanning button reads as a banner rather than a control.
            GameButton(
                label = stringResource(Res.string.table_see_score),
                tone = ButtonTone.PLAY,
                onClick = onSee,
                modifier = Modifier.widthIn(max = RoundOverWidth).fillMaxWidth(),
            )
        }
    }
}

/**
 * The round's fact, from the side of whoever is reading it: the sign, who won, the points, and
 * the two hands that settled it. `caller` is null when the reader made the call ([calledBy]), so
 * the headline is theirs; otherwise it is the coalition's, which a level round counts as lost.
 *
 * Nothing at all where nobody called — there were no sides, so a fireworks or a sad face would
 * both be a lie, and `score_deck_ended` in the sheet is the honest account of that round.
 */
@Composable
private fun Won(verdict: RoundVerdict, caller: String?) {
    val won = verdict.viewerWon ?: return
    val ink = if (won) Rail.gold else Rail.ink
    val said = when {
        caller == null && won -> Res.string.table_round_you_won
        caller == null -> Res.string.table_round_you_lost
        won -> Res.string.table_round_coalition_won
        else -> Res.string.table_round_coalition_lost
    }

    // The sign is drawn, a burst or a frown, where it used to be typed as an emoji, which was a
    // different picture on every phone and was read aloud ahead of the sentence. Silent now:
    // the words beside it say who won, and the shape says it beside the gold.
    Row(
        horizontalArrangement = Arrangement.spacedBy(SignGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextMark(fontSize = VerdictSize, ink = ink) { if (won) drawBurst(it) else drawFrown(it) }
        Text(
            text = stringResource(said),
            fontSize = VerdictSize,
            fontWeight = FontWeight.Bold,
            color = ink,
            textAlign = TextAlign.Center,
            // Wraps beside the mark rather than pushing it off the strip at a large system font.
            modifier = Modifier.weight(1f, fill = false),
        )
    }

    // Both sides' points, so the sentence answers "and what did that cost?" without the table.
    // Signed here rather than in the words: a minus belongs to the number, and nineteen
    // translations should not each have to remember that.
    val mine = verdict.callerPoints.signed()
    val theirs = verdict.coalitionPoints.signed()
    Text(
        text = if (caller == null) {
            stringResource(Res.string.table_round_points_you_called, mine, theirs)
        } else {
            stringResource(Res.string.table_round_points_they_called, caller, mine, theirs)
        },
        fontSize = VerdictBodySize,
        color = Rail.inkDim,
        textAlign = TextAlign.Center,
    )

    // The two hands that decided it, so "won" never stands without the number it won on: a
    // member whose own hand was the worst at the table sees the teammate's that beat the call.
    // `totals()`, never a `when` over the outcome here (Standings says why: Kotlin/Native).
    val (callerTotal, best) = verdict.outcome.totals() ?: return
    Text(
        text = stringResource(Res.string.score_versus, callerTotal, best),
        fontSize = VerdictBodySize,
        color = Rail.inkDim,
        textAlign = TextAlign.Center,
        modifier = Modifier.padding(bottom = DialogGap),
    )
}

/**
 * The name of whoever called, or null when nobody did or [viewerId] did.
 *
 * By id, never by name: the human's seat is called "You", so a lookup that only asked for the
 * caller's name handed the strip "You" for the reader's own call, and the player who called and
 * won was told the coalition had (review of `round-strip-hides-deciding-hand`, 2026-12-06).
 */
private fun calledBy(result: RoundResult, viewerId: String): String? {
    val id = result.callerId?.takeIf { it != viewerId } ?: return null
    return result.seats.firstOrNull { it.first == id }?.second
}

private val VerdictSize = 20.sp
private val VerdictBodySize = 14.sp

/** Between the drawn sign and the sentence it stands beside. */
private val SignGap = 8.dp

/** The widest "See the score" needs to be, on any screen. */
private val RoundOverWidth = 420.dp

/**
 * Counts one solo round, and hands back the way to say it finished.
 *
 * Counted from the screen rather than from the engine, because a round the model finished and
 * the player walked out of is a different fact from one they watched end, and only the screen
 * can tell them apart. Abandonment is therefore the *default*: `DisposableEffect` fires
 * however the screen goes away — a quit, a back gesture, the app being killed mid-recompose —
 * and seeing the score overwrites it first. Once per round, whichever happens.
 */
@Composable
private fun rememberRoundCount(game: LocalGame): (Boolean) -> Unit {
    val counting = LocalCounting.current
    val startedAt = remember(game.round) { elapsedMs() }
    val counted = remember(game.round) { mutableStateOf(false) }

    val count = remember(game.round, counting) {
        fun(finished: Boolean) {
            if (!counted.value) {
                counted.value = true
                counting.record(
                    AnalyticsEvent.SoloRound(
                        finished = finished,
                        difficulty = game.difficulty.counted(),
                        turns = game.session.view.value.turnNumber,
                        durationMs = (elapsedMs() - startedAt).toDouble(),
                    ),
                )
            }
        }
    }

    DisposableEffect(count) { onDispose { count(false) } }
    return count
}

/**
 * Adds this round to what the device remembers about its owner.
 *
 * Written when the score sheet opens rather than when the round ends, so a round the player
 * never looked at is not counted — the same rule `rememberRoundCount` uses for the anonymous
 * count, and for the same reason: a round abandoned mid-way is a different fact from one
 * played out.
 *
 * `remember(result)` makes it once per round. Without it, every recomposition while the sheet
 * is open would add another win.
 */
@Composable
private fun RecordRound(result: RoundResult, viewerId: String) {
    val vault = LocalVault.current
    remember(result) {
        vault?.let { it.saveStats(it.loadStats().plus(result, viewerId) ?: return@let) }
    }
}

/**
 * The help sheet's two facts: whether it is up, and the one card it was asked about — null
 * for the whole reference, which is what the "?" opens.
 */
private class HelpState {
    var open by mutableStateOf(false)
        private set
    var focus by mutableStateOf<HelpTopic?>(null)
        private set

    fun show(topic: HelpTopic?) {
        focus = topic
        open = true
    }

    fun dismiss() {
        open = false
    }
}
