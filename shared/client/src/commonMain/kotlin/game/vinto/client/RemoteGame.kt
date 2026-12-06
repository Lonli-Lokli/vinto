package game.vinto.client

import game.vinto.engine.PlayerView
import game.vinto.engine.PublicReveal
import game.vinto.protocol.ClientMessage
import game.vinto.protocol.LobbyView
import game.vinto.protocol.NoticeSeverity
import game.vinto.protocol.PROTOCOL_VERSION
import game.vinto.protocol.PlayerProfile
import game.vinto.protocol.ProtocolJson
import game.vinto.protocol.RoundResult
import game.vinto.protocol.ServerMessage
import game.vinto.protocol.UPDATE_NEEDED_CODE
import game.vinto.shapes.CoalitionPlan
import game.vinto.shapes.GameAction
import game.vinto.shapes.GamePhase
import game.vinto.shapes.PlanEdit
import game.vinto.shapes.TableTalk
import game.vinto.shapes.actorId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonNull

/**
 * Where this client stands with the room service. [Reconnecting] is a state rather than a
 * spinner because the session keeps working through it — the seat is held by its token, and
 * the resync lands the table on the present when the socket comes back.
 */
sealed interface ConnectionState {
    data object Connecting : ConnectionState
    data object Connected : ConnectionState
    data class Reconnecting(val attempt: Int) : ConnectionState

    /**
     * Over for good: the room closed, the session ended, or the player left.
     *
     * [trouble] is set only when the connection ended because it could not be made — a code
     * nobody has, a closed service, a room that never answered. It is what lets a lobby tell
     * "this room finished" apart from "we never got there", which are the same sentence to the
     * old code and completely different things to the person reading it: one is over and the
     * other is worth another go.
     */
    data class Closed(val reason: String, val trouble: RoomTrouble? = null) : ConnectionState
}

/**
 * What happened to a message handed to the wire.
 *
 * A value rather than an exception, because the four platforms fail four different ways and
 * "catch the ones we thought of" is how a dropped socket became a crash rather than a refused
 * move. A `when` over these two is exhaustive, so a caller cannot forget the second.
 */
sealed interface SendOutcome {
    data object Sent : SendOutcome
    data class Failed(val reason: String) : SendOutcome
}

/**
 * One room, from this client's side: the socket, the lobby, and — once dealt — the game.
 *
 * The split between this class and [RemoteGameSession] mirrors the room's own life. A room
 * exists before any game does, so the connection and the lobby live here; a session exists
 * per **deal**, appearing on [session] when a view first arrives and replaced wholesale on
 * the next `started` — the same "new round, new session" shape `LocalGame` has, which is
 * what lets a screen key on the session instance in both worlds.
 *
 * Reconnects are this class's whole reason to be a loop: the socket drops, the seat token
 * survives in the vault, and the loop joins again with backoff and resyncs the session's
 * cursor. A player who tunnels through a dead spot comes back to the present, not to a
 * replay of everything they missed — the catch-up collapses to one frame by design.
 */
@Suppress("TooManyFunctions")
/**
 * What a player is told when a move never left the phone.
 *
 * English in a module with no resources, like the sentences beside it — these reasons are
 * still `String`, and the rest of the client moved to typed messages (`Say`, `Ask`, `Label`)
 * precisely so the UI could render them in the phone's language. `dispatch` returning
 * `String?` is the last of that work; recorded here rather than done, because it is a seam
 * change and not this fix.
 */
private const val FAILED_TO_SEND = "The move did not reach the room."

class RemoteRoom(
    private val connector: RoomConnector,
    val code: String,
    private val vault: Vault,
    private val nickname: String,
    scope: CoroutineScope,
    /**
     * What this client is, for the one count that is about online players.
     *
     * Supplied by the app rather than discovered here, because `shared/client` has no platform
     * and `NoNetworkGuardTest` is the reason it must not grow one. Last and defaulted, so every
     * test and every caller that does not care sends nothing and is simply not counted.
     */
    private val client: ClientFacts = ClientFacts(),
) {
    private val _connection = MutableStateFlow<ConnectionState>(ConnectionState.Connecting)
    val connection: StateFlow<ConnectionState> = _connection.asStateFlow()

    private val _lobby = MutableStateFlow<LobbyView?>(null)
    val lobby: StateFlow<LobbyView?> = _lobby.asStateFlow()

    private val _faces = MutableStateFlow<Map<String, PlayerProfile>>(emptyMap())

    /**
     * What each seat looks like, by name — the face its owner chose, not one derived from
     * whatever they happen to be called.
     *
     * Keyed by name because that is what every draw site already has: the felt, the rail, the
     * standings and the coalition board all take a nickname, and threading a seat index through
     * five of them to key this map would be a worse change than the one that makes the key safe.
     * `uniqueNickname` is what makes it safe — no two seats at a table share a name, which was
     * worth fixing on its own account.
     *
     * **Accumulated rather than replaced.** The lobby is a pre-game broadcast: once the room
     * deals, no more of them arrive, so a map rebuilt from the current lobby would be empty for
     * the whole game — which is precisely when the faces are wanted. Seats do not change
     * identity mid-round, so the last thing said about a name stays true.
     *
     * Kept beside the engine's view rather than inside it on purpose. A face is presentation;
     * `GameState` is hashed, replayed and compared against a frozen corpus, and putting a
     * picture in it would move every recorded hash for something no rule depends on.
     */
    val faces: StateFlow<Map<String, PlayerProfile>> = _faces.asStateFlow()

    /** The rounds played so far, as the room reports them. The score screen's source. */
    private val _standings = MutableStateFlow<List<RoundResult>>(emptyList())
    val standings: StateFlow<List<RoundResult>> = _standings.asStateFlow()

    private val _session = MutableStateFlow<RemoteGameSession?>(null)
    val session: StateFlow<RemoteGameSession?> = _session.asStateFlow()

    private val _seat = MutableStateFlow<Int?>(null)
    val seat: StateFlow<Int?> = _seat.asStateFlow()

    /** The session is over but the room still stands — the scoreboard's closing line. */
    private val _ended = MutableStateFlow<String?>(null)
    val ended: StateFlow<String?> = _ended.asStateFlow()

    /** Refusals that belong to no dispatch — a lobby op the room said no to. */

    /**
     * What the room asked to have said once, off the game — a newer build waiting, so far.
     * Held until the screen has shown it and called [dismissNotice], so a notice that arrives
     * while a dialog is up, or before the screen exists, is not lost.
     */
    private val _notice = MutableStateFlow<RoomNotice?>(null)
    val notice: StateFlow<RoomNotice?> = _notice.asStateFlow()

    private val _notices = MutableSharedFlow<String>(
        extraBufferCapacity = NOTICE_BUFFER,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val notices: SharedFlow<String> = _notices.asSharedFlow()

    private var socket: RoomSocket? = null
    private val sender: CoroutineScope = scope
    private var running: Job? = scope.launch { run() }

    /**
     * Seats with a change in flight, so the lobby can spin the seat rather than the screen.
     *
     * Adding a bot is a message, not a call: it goes out and the answer arrives later as a
     * whole new lobby. Between those two moments the button has visibly done nothing, and a
     * person taps it again — which is how a table ends up with two bots nobody asked for. The
     * seat holds a spinner instead, which says *where* the wait is; a bar across the top would
     * say only that something, somewhere, is happening.
     */
    private val _pendingSeats = MutableStateFlow<Set<Int>>(emptySet())
    val pendingSeats: StateFlow<Set<Int>> = _pendingSeats.asStateFlow()

    // ------------------------------------------------------------------ the lobby's verbs

    /** The screen has said the notice. */
    fun dismissNotice() {
        _notice.value = null
    }

    /** Adds a bot to the first free seat — which is the one the room will fill, so it spins. */
    fun addBot() {
        _lobby.value?.seats?.firstOrNull { !it.occupied }?.let { markPending(it.index) }
        fire(ClientMessage.AddBot(token()))
    }

    fun removeBot(seat: Int) {
        markPending(seat)
        fire(ClientMessage.RemoveBot(token(), seat))
    }

    fun nextRound() = fire(ClientMessage.NextRound(token()))

    /**
     * Asks for more time on the open toss-in window.
     *
     * Fire-and-forget like the other verbs: a granted extension arrives as an empty events
     * message whose view carries the refreshed [game.vinto.engine.PlayerView.tossInMsRemaining],
     * and a refusal — asking when the window is not waiting on this seat, or after the
     * room's per-window allowance is spent — arrives on [notices].
     */
    fun moreTime() = fire(ClientMessage.MoreTime(token()))

    /**
     * Holds a seat pending until the next lobby broadcast, or until the room has plainly not
     * answered.
     *
     * The timeout is the point rather than a belt: a refused op comes back as a notice and no
     * new lobby, and a socket that drops mid-request comes back as nothing at all. Without it
     * the seat spins for as long as the room is open, which is the failure mode people
     * remember about lobbies.
     */
    private fun markPending(seat: Int) {
        _pendingSeats.value = _pendingSeats.value + seat
        sender.launch {
            delay(PENDING_TIMEOUT_MS)
            _pendingSeats.value = _pendingSeats.value - seat
        }
    }

    private fun remember(lobby: LobbyView) {
        val named = lobby.seats.mapNotNull { seat ->
            val name = seat.nickname?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            // A *ground* is what says there is a person here, not a face family.
            //
            // This used to require `avatarKind`, so a player who had never opened the face
            // picker was skipped entirely — no entry in `LocalFaces`, so the felt fell through
            // to `portraitFor`, and a minted nickname matches none of the four elements, so
            // every one of them was dealt Gale's emblem. Gale is pewter. That is the grey.
            //
            // The room sends all three for a person and none of them for a bot, so a ground is
            // exactly the test for "somebody is sitting here" — and a bot keeps the emblem its
            // name picks, which is still the better answer than a mark it never chose. A client
            // older than protocol 3 sends no ground either, and falls back the same way.
            val ground = seat.avatarGround ?: return@mapNotNull null
            name to PlayerProfile(
                nickname = name,
                avatarKind = seat.avatarKind ?: 0,
                avatarSeed = seat.avatarSeed ?: 0,
                avatarGround = ground,
            )
        }
        if (named.isNotEmpty()) _faces.value = _faces.value + named
    }

    /**
     * Steps out of the room, keeping the seat.
     *
     * The socket closes and nothing is sent, so the room cannot tell this from a tunnel and
     * holds the seat — which is the point. The token stays vaulted and the seat is reclaimable
     * until the room dies. [quit] is the other exit, the one that gives the seat up.
     */
    fun leave() {
        _connection.value = ConnectionState.Closed("left the room")
        socket?.close()
        running?.cancel()
        running = null
    }

    /**
     * Gives the seat up for good, rather than merely closing the socket.
     *
     * [leave] and this used to be the same thing, and that is the bug it fixes: a closed socket
     * is indistinguishable from a tunnel, so the room held the seat either way and a player who
     * backed out and opened another room left the first one holding a chair for somebody who was
     * never coming back. Stepping out is still [leave]; this is the Leave button.
     *
     * The message goes first and the socket closes after, because closing it first would drop
     * the very frame that says why. Best-effort by nature — if it does not arrive, the seat
     * behaves exactly as it did before this existed, which is a held seat and not a lost one.
     */
    fun quit() {
        sender.launch {
            // In the same coroutine as the close, and before it: `fire` would launch a second
            // one and `leave` would then race it, dropping the very frame that says why. A send
            // into a dying socket fails quietly: the seat then behaves as it did before this
            // existed — held, not lost — which is the right way for a best-effort exit to fail.
            recovering({ socket?.send(encode(ClientMessage.Leave(token()))) }) { }
            leave()
        }
    }

    /**
     * Tries again, after the loop gave up on a room it could not reach.
     *
     * Only from a [ConnectionState.Closed] that carries a [RoomTrouble] — a room that actually
     * ended has nothing to go back to, and a live connection does not need this. Without it,
     * giving up would be a worse answer than the old spinner: at least the spinner was still
     * trying.
     */
    fun retry() {
        val closed = _connection.value as? ConnectionState.Closed ?: return
        if (closed.trouble == null || running?.isActive == true) return
        _connection.value = ConnectionState.Connecting
        running = sender.launch { run() }
    }

    // ------------------------------------------------------------------ the loop

    /**
     * Opens the socket, and keeps opening it — but not for ever, and not for every reason.
     *
     * This used to catch every exception and back off, which made a mistyped room code
     * indistinguishable from a tunnel: both were a spinner, for ever, with nothing on the
     * screen that could tell a person which one they were looking at or that waiting would
     * never help. Two rules fix that, and they are different rules:
     *
     *  - **A permanent trouble stops it at once.** A code the registry never issued, a service
     *    that is closed, a request the room refused: trying again cannot change the answer, so
     *    the room closes with the reason and the lobby says it.
     *  - **Never having connected is itself a limit.** A dropped socket mid-game is worth
     *    retrying for a long time — the seat is held by its token and the resync lands the
     *    table on the present — but a room that has never once answered is, after a handful of
     *    tries, a room this player is not going to reach today. Giving up is what lets the
     *    lobby offer another go, which is the honest version of retrying for ever.
     */
    private suspend fun run() {
        var attempt = 0
        var everConnected = false
        while (sender.isActive) {
            recovering({
                _connection.value = if (attempt == 0) {
                    ConnectionState.Connecting
                } else {
                    ConnectionState.Reconnecting(attempt)
                }
                // Exhaustive: the connector answers rather than throwing, so "the room said
                // no" and "the socket opened" are two branches the compiler counts. A
                // permanent refusal — a code nobody has, a service that is closed — ends the
                // loop here rather than being retried into a spinner that never stops.
                when (val answer = connector.connect(code)) {
                    is RoomAnswer.Failed -> {
                        if (permanent(answer.trouble)) {
                            forgetIfGone(answer.trouble)
                            _connection.value = ConnectionState.Closed(answer.reason, answer.trouble)
                            return
                        }
                    }

                    is RoomAnswer.Ok -> {
                        val opened = answer.value
                        socket = opened
                        everConnected = true
                        // The face goes with the name, so the other seats see the one its owner
                        // sees rather than a mark derived from whatever they happen to be called.
                        val mine = vault.identity { 0 }
                        val join = ClientMessage.Join(
                            token(),
                            nickname,
                            avatarKind = mine.avatarKind.takeIf { mine.hasAvatar },
                            avatarSeed = mine.avatarSeed.takeIf { mine.hasAvatar },
                            // The ground travels whether or not a *face* was chosen, and that is
                            // the fix for a colour that was picked and never seen: it used to be
                            // sent only alongside a face family, so choosing a colour alone left
                            // the room holding the default — the first entry in the palette, a
                            // pale pewter, which every unchosen player then wore at once.
                            // `Identity` always has a ground now, derived from the guest id when
                            // nobody picked one, so there is always something true to send.
                            avatarGround = mine.avatarGround,
                            protocol = PROTOCOL_VERSION,
                            platform = client.platform,
                            locale = client.locale,
                            build = client.build,
                        )
                        opened.send(encode(join))

                        for (text in opened.incoming) {
                            attempt = 0
                            handle(text)
                        }
                    }
                }
            }) {
                // The socket died while it was open — reading and writing still throw, since a
                // stream that ends is not an answer. The rules below are the whole handling.
            }

            if (_connection.value is ConnectionState.Closed) return
            attempt++
            if (!everConnected && attempt >= FIRST_TRIES) {
                _connection.value = ConnectionState.Closed(UNREACHABLE, RoomTrouble.OFFLINE)
                return
            }
            delay(backoffMs(attempt))
        }
    }

    private fun handle(text: String) {
        val message = try {
            ProtocolJson.decodeFromString(ServerMessage.serializer(), text)
        } catch (_: IllegalArgumentException) {
            // A message this build does not know is a newer room being additive; skip it.
            return
        }

        when (message) {
            is ServerMessage.Joined -> joined(message)
            is ServerMessage.Lobby -> {
                _lobby.value = message.lobby
                remember(message.lobby)
                // The lobby is the authority on who is sitting where, so its arrival is what
                // ends every wait — whichever seat the room actually changed.
                _pendingSeats.value = emptySet()
            }
            is ServerMessage.Said -> _session.value?.heard(message.talk)
            is ServerMessage.Started -> started(message)
            is ServerMessage.BetweenRounds -> {
                _standings.value = message.standings
                _session.value?.landOn(message.view, message.nextIndex)
            }

            is ServerMessage.Events -> _session.value?.applyEvents(message)
            is ServerMessage.Sync -> _session.value?.applySync(message)
            is ServerMessage.Ended -> _ended.value = message.reason
            is ServerMessage.Closed -> {
                _connection.value = ConnectionState.Closed(message.reason)
                socket?.close()
            }

            // The room says "too old" as a notice before it says it as a refusal, for the builds
            // that can show only the first (`ProtocolFloorTest`). This one can show the second
            // properly, and a dialog offering "not now" to a room that will not seat it would be
            // the one sentence twice with a false choice in it — so the notice *is* the refusal.
            is ServerMessage.Notice -> if (message.code == UPDATE_NEEDED_CODE) {
                tooOld(message.message)
            } else {
                _notice.value = RoomNotice(
                    code = message.code,
                    message = message.message,
                    warning = message.severity == NoticeSeverity.WARNING,
                )
            }

            is ServerMessage.Error -> {
                // The one refusal no retry can answer: the room's floor is above this build.
                // Final, and said as a trouble the screen acts on rather than a line it shows.
                if (message.code == UPDATE_NEEDED_CODE) {
                    tooOld(message.message)
                    return
                }
                val handled = _session.value?.refused(message.message) == true
                if (!handled) _notices.tryEmit(message.message)
            }
        }
    }

    /** The room will not seat this build: final, and a trouble the screen answers with the store. */
    private fun tooOld(said: String) {
        _connection.value = ConnectionState.Closed(said, RoomTrouble.UPDATE_NEEDED)
        socket?.close()
    }

    private fun joined(message: ServerMessage.Joined) {
        // The one message that carries the raw token; it goes into the vault before anything
        // else happens, because it is delivered exactly once and it *is* the seat.
        vault.saveSeatToken(code, message.token)
        _seat.value = message.seat
        _lobby.value = message.lobby
        _connection.value = ConnectionState.Connected

        val view = message.view
        val session = _session.value
        when {
            // Reconnected mid-game: the session survives; ask for what it missed. The sync
            // that answers jumps the cursor and lands the table on the present.
            session != null -> fire(ClientMessage.Resync(session.cursor))
            // An app restarted mid-game: a new session, landing on the plan as it stands.
            view != null -> _session.value = newSession(view, message.nextIndex, message.plan)
            else -> Unit // a lobby; the session appears with the deal
        }
    }

    private fun started(message: ServerMessage.Started) {
        message.standings?.let { _standings.value = it }
        val view = message.view ?: return
        // A new deal is a new session, replaced wholesale — the same "new round, new
        // session" shape LocalGame has, so screens key on the instance in both worlds.
        _session.value = newSession(view, message.nextIndex)
    }

    private fun newSession(view: PlayerView, nextIndex: Int, plan: CoalitionPlan? = null) =
        RemoteGameSession(
            initialView = view,
            initialNextIndex = nextIndex,
            initialPlan = plan,
            token = ::token,
            sendText = ::sendOrSay,
        )

    /**
     * Puts one message on the wire and **answers** rather than throwing.
     *
     * It used to be `socket?.send(text) ?: error("not connected")`, and the caller caught
     * `TimeoutCancellationException` and `IllegalStateException`. That works for exactly the
     * two failures somebody thought of: a socket that is gone, and a room that does not
     * answer. It does not cover the one that actually happens — the socket is *there* and the
     * write fails — which is an `IOException` on Android, a `CompletionException` on the JVM,
     * a wrapped `NSError` on iOS and a `DOMException` in a browser, none of them caught, all
     * of them reaching the top of a coroutine and ending the app.
     *
     * So the failure is a value. [Sent] and [SendFailed] are a sealed pair, the caller has to
     * `when` on them, and a platform inventing a fifth exception type cannot get past here.
     */
    private suspend fun sendOrSay(text: String): SendOutcome {
        val open = socket ?: return SendOutcome.Failed("not connected")
        // Every platform fails its own way and there is no useful common supertype — not even
        // `Exception`, which a browser's `JsException` is not ([recovering]). What matters is
        // that this is the *only* place that has to know, and that what leaves it is a value the
        // compiler makes the caller read.
        //
        // The exception's own message is deliberately dropped. This reason is *shown to the
        // player*, and the messages are plumbing: OkHttp's send returns false when the socket has
        // gone and this threw `error("socket closed")`, which is what a real game put on the felt
        // in red under the prompt. It is the same fault `troubled()` exists for — true, addressed
        // to somebody who works on this, and no use at all to somebody holding five cards.
        return recovering({
            open.send(text)
            SendOutcome.Sent
        }) { SendOutcome.Failed(FAILED_TO_SEND) }
    }

    private fun token(): String? = vault.seatToken(code)

    /**
     * A room that is not there any more stops being offered on the front door.
     *
     * The door keeps a way back into the room this device stepped out of, and offers it from
     * the vault rather than by asking the service first — so that it works on a bad network,
     * and so a refusal is handled here, on the way in, like every other refusal. This is the
     * half that was missing: nothing ever wrote the refusal down, so a deleted room went on
     * being offered for ever, "return to your room" pointing at a table that no longer exists.
     *
     * Narrow on purpose. Only the two answers that mean *the table is not there* forget it;
     * offline, busy and a build below the room's floor all leave the seat alone, because in
     * each of those the seat may well still be waiting. And only this room's own entry, so a
     * device that has since walked into another room is untouched.
     */
    private fun forgetIfGone(trouble: RoomTrouble) {
        val gone = trouble == RoomTrouble.NO_SUCH_ROOM || trouble == RoomTrouble.CLOSED
        if (gone && vault.currentRoom().equals(code, ignoreCase = true)) vault.forgetRoom()
    }

    private fun fire(message: ClientMessage) {
        sender.launch {
            // A send into a dying socket fails quietly; the reconnect loop is already on it.
            recovering({ socket?.send(encode(message)) }) { }
        }
    }

    private fun encode(message: ClientMessage): String =
        ProtocolJson.encodeToString(ClientMessage.serializer(), message)

    private companion object {
        const val NOTICE_BUFFER = 16

        /**
         * How long a seat may sit pending before the spinner gives up.
         *
         * Long enough that a slow round trip is not mistaken for a lost one, short enough
         * that nobody watches it: a lobby op is one message each way, so five seconds is
         * already far past normal.
         */
        const val PENDING_TIMEOUT_MS = 5_000L

        /**
         * How many times a room that has never answered is tried before the loop gives up.
         *
         * Three, which with the backoff below is about seven seconds — long enough to ride out
         * a phone changing networks, short enough that nobody is left watching a spinner that
         * has already decided. Once a socket has opened this stops applying entirely: a seat
         * mid-game is worth reconnecting to for as long as the player leaves the app open.
         */
        const val FIRST_TRIES = 3

        /** The reason a lobby shows when the room never answered. Rendered, not printed raw. */
        const val UNREACHABLE = "unreachable"

        const val BACKOFF_BASE_MS = 1_000.0
        const val BACKOFF_CAP_MS = 15_000.0

        fun backoffMs(attempt: Int): Long {
            var wait = BACKOFF_BASE_MS
            repeat(attempt - 1) { wait = minOf(wait * 2, BACKOFF_CAP_MS) }
            return wait.toLong()
        }
    }
}

/**
 * One dealt round, over the wire — the same [GameSession] surface the local game has, which
 * is the whole point (design R1/C1): `GameHolder`, `CardStage` and every screen above them
 * cannot tell this from a [LocalGameSession].
 *
 * Frames are built exactly the way the local session builds them: per event, from the view
 * before and the view after, through the same [choreograph] — the per-event views riding on
 * the wire (choreography change 4.1) exist precisely so this line of code could. Catch-up
 * paths (a `sync`, entries without views) collapse to a single frame that lands the table on
 * the present; that is the design, not a shortcut — nobody wants a replay of the minute
 * their tunnel ate.
 *
 * A dispatch resolves against the wire: the server echoes every accepted action back in the
 * events (nobody applies optimistically), so acceptance is "my echo arrived" and refusal is
 * the `error` that came instead.
 */
class RemoteGameSession internal constructor(
    initialView: PlayerView,
    initialNextIndex: Int,
    private val token: () -> String?,
    private val sendText: suspend (String) -> SendOutcome,
    initialPlan: CoalitionPlan? = null,
) : GameSession {

    /**
     * The coalition's shared plan, as the room last sent it.
     *
     * Set from whichever message carries it — every `events`, `sync` and `joined` does — so a
     * lane locking on an ordinary action, a reconnect and a restarted app all land on the
     * present board. The room is the authority; nothing here edits the copy locally.
     */
    private val _plan = MutableStateFlow(initialPlan)
    override val plan: StateFlow<CoalitionPlan?> = _plan.asStateFlow()

    private val _reveals = MutableStateFlow<List<PublicReveal>>(emptyList())
    override val reveals: StateFlow<List<PublicReveal>> = _reveals.asStateFlow()

    private val _view = MutableStateFlow(initialView)
    override val view: StateFlow<PlayerView> = _view.asStateFlow()

    override val playerId: String = initialView.viewerId

    private val _events = MutableSharedFlow<SessionEvent>(
        replay = 1,
        extraBufferCapacity = BUFFER,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val events: SharedFlow<SessionEvent> = _events.asSharedFlow()

    // Handed out once, never replayed — see `GameSession.frames`.
    private val _frames = Channel<List<Frame>>(
        capacity = BUFFER,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val frames: Flow<List<Frame>> = _frames.receiveAsFlow()

    // Nobody narrates an online game yet: narration reads full states, and a client has
    // only views. The strip stays empty rather than wrong.
    private val _away = MutableStateFlow<Set<String>>(emptySet())
    override val away: StateFlow<Set<String>> = _away.asStateFlow()

    /** What the table has said. Fed by the room; see [heard]. */
    private val _talk = MutableSharedFlow<TableTalk>(
        replay = TALK_REPLAY,
        extraBufferCapacity = TALK_BUFFER,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val talk: SharedFlow<TableTalk> = _talk.asSharedFlow()

    private val _log = MutableStateFlow<List<Say>>(emptyList())
    override val log: StateFlow<List<Say>> = _log.asStateFlow()

    override val isOver: Boolean get() = _view.value.phase == GamePhase.SCORING

    /** The log index this session has seen through — the resync cursor. */
    var cursor: Int = initialNextIndex
        private set

    private var pending: CompletableDeferred<String?>? = null
    private var pendingAction: GameAction? = null

    override suspend fun dispatch(action: GameAction): String? {
        // What a final-round peek showed the person is said aloud first ([peekSaidAloud]). The
        // room applies one socket's messages in order, so the claim lands before the move that
        // ends the peek and before any bot moves after it. A claim that fails to go is not a
        // reason to hold the move back.
        peekSaidAloud(_view.value, action).forEach { send(it) }
        return send(action)
    }

    /** One action on the wire, answered by the room's echo or a refusal. */
    private suspend fun send(action: GameAction): String? {
        val waiter = CompletableDeferred<String?>()
        pending = waiter
        pendingAction = action

        return try {
            val outcome = sendText(
                ProtocolJson.encodeToString(
                    ClientMessage.serializer(),
                    ClientMessage.Action(token(), action),
                ),
            )
            // Exhaustive, so a move that never left the phone is a refusal the player is
            // shown rather than an exception nobody catches. `dispatch` already had a channel
            // for saying no — its `String?` return — and the send path was throwing past it.
            when (outcome) {
                is SendOutcome.Failed -> outcome.reason
                SendOutcome.Sent -> withTimeout(DISPATCH_TIMEOUT_MS) { waiter.await() }
            }
        } catch (_: TimeoutCancellationException) {
            "the room did not answer"
        } finally {
            pending = null
            pendingAction = null
        }
    }

    /**
     * Who a bot is covering, and the table told when that changes.
     *
     * The room sends the whole set on every batch, so the news is in the *difference*. Both
     * directions are worth a line: a seat being taken over is the largest thing that can
     * happen to a table without a card moving, and it used to arrive as nothing but one small
     * mark on a plate — which is how a machine playing somebody's seat read, from every other
     * seat, as that person playing at machine speed.
     */
    private fun noteWhoIsCovered(now: Set<String>) {
        val lines = awayChanges(_away.value, now, _view.value)
        _away.value = now
        if (lines.isNotEmpty()) _log.value = (_log.value + lines).takeLast(LOG_LENGTH)
    }

    /**
     * One sentence off the socket.
     *
     * Into the **log** as well as the flow, because the log is the strip a screen already
     * draws and `Say` is already its vocabulary. A channel that only reached a flow nobody
     * collected was a channel wired to nothing.
     */
    internal fun heard(said: TableTalk) {
        _talk.tryEmit(said)
        val nicknames = _view.value.players.associate { it.id to it.nickname }
        _log.value = (_log.value + spoken(said, playerId, nicknames)).takeLast(LOG_LENGTH)
    }

    /**
     * Says one thing.
     *
     * Fire-and-forget, unlike [dispatch]: nothing waits on a sentence, and the room's answer
     * to talk is the broadcast itself. The seat rule is checked here as well as at the room's
     * door, so a screen that tried to speak for somebody else is refused before it reaches the
     * wire — the same rule in both places, which is what stops a solo game and a room being
     * two different games.
     */

    /** Ends this seat's share of the confer window; the room closes it when all have said so. */
    override suspend fun doneConferring(): String? =
        when (
            val outcome = sendText(
                ProtocolJson.encodeToString(
                    ClientMessage.serializer(),
                    ClientMessage.DoneConferring(token()),
                ),
            )
        ) {
            is SendOutcome.Failed -> outcome.reason
            SendOutcome.Sent -> null
        }

    override suspend fun say(talk: TableTalk): String? {
        if (talk.by != playerId) return "you may only speak as $playerId"
        return fireAndForget(ClientMessage.Say(talk))
    }

    /**
     * One part of the plan, changed. The room merges it and the board comes back on an
     * `events`; a refusal comes back as an `error` the session reports like any other.
     */
    override suspend fun editPlan(edit: PlanEdit): String? =
        fireAndForget(ClientMessage.EditPlan(token(), edit))

    override suspend fun agreePlan(agree: Boolean): String? =
        fireAndForget(ClientMessage.AgreePlan(token(), agree))

    /** Talk-shaped sends: nothing waits on them, and the room's answer is the broadcast. */
    private suspend fun fireAndForget(message: ClientMessage): String? =
        when (val outcome = sendText(ProtocolJson.encodeToString(ClientMessage.serializer(), message))) {
            is SendOutcome.Failed -> outcome.reason
            SendOutcome.Sent -> null
        }

    // ------------------------------------------------------------------ fed by RemoteRoom

    internal fun applyEvents(message: ServerMessage.Events) {
        noteWhoIsCovered(message.away.toSet())
        _plan.value = message.plan
        // What the bots said while making these moves, in step with the moves it comments on.
        message.said.forEach(::heard)
        val fresh = message.events.filter { it.index >= cursor }
        val batch = mutableListOf<Frame>()
        var bots = 0
        var jumped = fresh.isEmpty() && message.view != null
        var last = _view.value

        for (entry in fresh) {
            val after = entry.view
            if (after == null) {
                // A stored entry with no view — a catch-up; the landing frame below covers it.
                jumped = true
            } else {
                val reveals = entry.revealed.map { PublicReveal(it.playerId, it.position, it.card) }
                val scenes = scenesFor(entry.action, last, after, reveals)
                // The reveals that stand follow the cards the same scenes move. See `following`.
                _reveals.value = _reveals.value.following(scenes, last, after) + reveals
                batch += Frame(entry.action, scenes, after)
                last = after
            }
            if (entry.byBot) bots++

            // The echo: this seat's own accepted action coming back is the dispatch
            // landing. Actorless actions (choosing a coalition leader names nobody) echo
            // with no player, so for those the action alone is the match.
            val mine = entry.playerId == playerId || entry.action.actorId == null
            if (mine && entry.action == pendingAction) {
                pending?.complete(null)
            }
        }

        cursor = maxOf(cursor, message.nextIndex)
        val landing = message.view ?: last
        if (jumped) batch += landingFrame(landing)

        deliver(batch, bots, landing)
    }

    internal fun applySync(message: ServerMessage.Sync) {
        noteWhoIsCovered(message.away.toSet())
        _plan.value = message.plan
        cursor = maxOf(cursor, message.nextIndex)
        val landing = message.view ?: return
        deliver(listOf(landingFrame(landing)), bots = 0, landing = landing)
    }

    /** `between-rounds`: the round is scored and this is where the table now stands. */
    internal fun landOn(view: PlayerView?, nextIndex: Int) {
        cursor = maxOf(cursor, nextIndex)
        // Between rounds there is no plan: the room threw last round's away at scoring.
        _plan.value = null
        view?.let { deliver(listOf(landingFrame(it)), bots = 0, landing = it) }
    }

    /**
     * @return true when the refusal answered a dispatch in flight.
     *
     * **False when nothing was waiting, and that is the point.** It used to answer true either
     * way, which told the caller "handled" about a refusal that had gone nowhere a player could
     * see: [SessionEvent.Refused] has no collector in the app, so the room's own words were
     * dropped on the floor. `say`, `editPlan`, `agreePlan`, `nextRound` and `moreTime` do not
     * hold a dispatch open, so those were exactly the refusals nobody was ever shown.
     *
     * The event is still emitted, for anything that does listen; the return value is what lets
     * `RemoteGame` fall through to `_notices`, which the room screen already draws.
     */
    internal fun refused(reason: String): Boolean {
        val waiter = pending ?: run {
            _events.tryEmit(SessionEvent.Refused(reason))
            return false
        }
        waiter.complete(reason)
        return true
    }

    /**
     * Publishes one batch: bots first, then the end if this batch reached it, then the view
     * — the same order the local session announces things in, because screens rely on it.
     *
     * `RoundEnded.points` stays empty here: what a round *paid* is the room's bookkeeping
     * and arrives in `between-rounds` standings ([RemoteRoom.standings]); the view knows
     * only the hands.
     */
    private fun deliver(batch: List<Frame>, bots: Int, landing: PlayerView) {
        if (bots > 0) _events.tryEmit(SessionEvent.BotsPlayed(bots))

        val wasOver = _view.value.phase == GamePhase.SCORING
        if (!wasOver && landing.phase == GamePhase.SCORING) {
            _events.tryEmit(
                SessionEvent.RoundEnded(scores = landing.scores.orEmpty(), points = emptyMap()),
            )
        }

        _view.value = landing
        if (batch.isNotEmpty()) _frames.trySend(batch)
    }

    /** A frame that lands the table somewhere without narrating the journey. */
    private fun landingFrame(view: PlayerView) =
        Frame(GameAction.Empty(JsonNull), scenes = emptyList(), view = view)

    private companion object {
        /** Enough of the conversation for a strip that subscribes mid-round to make sense. */
        const val TALK_REPLAY = 16

        /** How much of the strip a screen keeps; the same as the local session's. */
        const val LOG_LENGTH = 24
        const val TALK_BUFFER = 64

        const val BUFFER = 64
        const val DISPATCH_TIMEOUT_MS = 10_000L
    }
}
