// Cloudflare entry point for the Vinto room — platform gate task 2a.3.
//
// This file is deliberately thin and deliberately JavaScript. Everything it knows is how
// to move bytes between sockets and storage; every decision about room state lives in
// Kotlin (`worker/src/jsMain/.../Room.kt`), compiled to the ES module imported below.
// That split is the point of the gate: it shows the Kotlin bundle running inside a Durable
// Object, which is where `GameEngine.reduce` will run once the engine is ported (design D9).
//
// Two invariants worth stating, because breaking either breaks hibernation:
//   1. No authoritative state is held in instance fields. The room lives in DO storage and
//      is read at the start of each handler. A hibernated object loses memory, not storage.
//   2. Per-socket state (which seat) rides on the socket via serializeAttachment, which
//      survives hibernation; a Map keyed by socket would not.

import {
  protocolVersion,
  botTookOverPoint,
  clientEventPoint,
  reconnectedPoint,
  roomCreatedPoint,
  roundEndPoint,
  roundStartPoint,
  seatFilledPoint,
  clientJoinedPoint,
  seatVacatedPoint,
  sessionEndedPoint,
  newRoom, joinRoom, viewForSeat, seatForToken, replayRecordingJson,
  addBot, removeBot, leaveRoom, lobbyView, updatePresence, nextAlarmAt,
  applyActionEnvelopes, sayEnvelopes, doneConferringEnvelopes, editPlanEnvelopes, agreePlanEnvelopes, readyEnvelopes, moreTimeEnvelopes, alarmEnvelopes, syncEnvelope,
  roundRecording,
  newRegistry, mintRoomCode, resolveRoomCode, resolveRoomCodeFor, looksLikeRoomCode,
  listPublicRooms, forgetRoom,
  registrySize, touchRoom, playersLiveEvent,
} from '../build/compileSync/js/main/productionExecutable/kotlin/vinto-kmp-worker.mjs';

/**
 * The known event names, and nothing else gets written.
 *
 * `POST /e` is public, so this is the allow-list that stops the store being filled with
 * whatever a stranger posts. It mirrors the sealed type in `shared/protocol`; a name not on
 * this list is dropped silently rather than answered with an error, because telling a scanner
 * which names are real is telling it something.
 */
import { emit } from './analytics.mjs';
import { parseDsn, reportError, roomContext } from './sentry.mjs';
import { callObject } from './durable.mjs';
import { keyMatches } from './secrets.mjs';

const CLIENT_EVENTS = new Set(['funnel', 'solo_round', 'lesson', 'failure']);

/** A client batch is small by construction; anything larger is not one of ours. */
const MAX_EVENT_BYTES = 8 * 1024;

/** The session buzzer, mirrored from `RoomCore.SESSION_MS` so a duration can be derived. */
const SESSION_SPAN_MS = 30 * 60 * 1000;
const MAX_EVENTS_PER_BATCH = 40;


/**
 * What this invocation cost, carried on every server event.
 *
 * A Durable Object gets 30 seconds of CPU per request and spends most of it on MCTS.
 * `PLATFORM-GATE.md` measured exactly one worst case at 1.6 s; the distribution is unknown,
 * and "what does a room cost" is the number that decides whether online play stays free.
 * Collecting it here is free, and it is the one thing no client could report.
 */
function costSince(startedAt, requests = 1) {
  return { wallMs: Date.now() - startedAt, requests };
}

const ROOM_KEY = 'room';

/**
 * Largest recording `/replay` will accept. The endpoint is public and CPU-bound — roughly
 * 1 ms per action — so an unbounded body is an invitation to spend someone else's compute.
 * The largest recording in the corpus is 141 KB; 1 MB leaves room without leaving a hole.
 */
const MAX_REPLAY_BYTES = 1_000_000;

/**
 * How many archived rounds one listing answers with.
 *
 * A listing is read by a person narrowing "Tuesday evening" down to one game, so it wants to
 * be a page rather than an export. An hour of play is far short of this; a whole day at a
 * scale that reached it would be asked an hour at a time, which is what the prefix is for.
 */
const ARCHIVE_PAGE = 1000;

/**
 * How many Durable Objects share the replay load. A Durable Object is single-threaded, so
 * one object would queue a batch of recordings behind each other; replay holds no state, so
 * spreading it costs nothing.
 */
const REPLAY_SHARDS = 8;

/**
 * A 32-byte secret, base64url, generated where the platform's random source is.
 *
 * The room issues one per seat and stores only its SHA-256 (design R3). The raw value exists
 * in exactly two places: the client that owns it, and the single message that delivered it.
 * Kotlin never reaches for randomness itself — the same rule the engine follows.
 */
function mintToken() {
  const bytes = crypto.getRandomValues(new Uint8Array(32));
  return btoa(String.fromCharCode(...bytes))
    .replace(/\+/g, '-')
    .replace(/\//g, '_')
    .replace(/=+$/, '');
}

const REGISTRY_KEY = 'registry';

/**
 * How many times to retry a code collision before giving up.
 *
 * At 900 million codes and a handful of live rooms a collision is vanishingly unlikely, so
 * three attempts is not a tuning parameter — it is the difference between "impossible" and
 * "impossible, and it says so if it happens".
 */
const MINT_ATTEMPTS = 3;

/**
 * The largest message a client may send.
 *
 * A game action is a few hundred bytes. This is not a tuning parameter so much as a refusal to
 * parse something that cannot be a move — JSON parsing is CPU, and CPU is what gets billed.
 */
const MAX_MESSAGE_BYTES = 8 * 1024;

/**
 * Sockets one room will hold.
 *
 * Four seats and a little slack for a reconnect racing its own close. Beyond that the extra
 * sockets are not players, and every one of them is memory the object has to carry.
 */
const MAX_SOCKETS_PER_ROOM = 8;

/**
 * The room-code namespace, as a single Durable Object (design R4).
 *
 * Everything that creates a room goes through here, which is exactly why it exists: a code
 * has to be minted before `idFromName` is ever called, so a stranger cannot conjure objects
 * out of query strings. It is also where the caps in phase 5 belong, since it is the only
 * place that knows how many rooms are live.
 */
export class Registry {
  constructor(ctx, env) {
    this.ctx = ctx;
    this.env = env;
  }

  async #load() {
    const stored = await this.ctx.storage.get(REGISTRY_KEY);
    if (stored) return stored;
    const fresh = newRegistry();
    await this.ctx.storage.put(REGISTRY_KEY, fresh);
    return fresh;
  }

  async fetch(request) {
    const url = new URL(request.url);
    let registryJson = await this.#load();

    if (request.method === 'POST' && url.pathname === '/mint') {
      const body = await request.json();

      // Retry on collision with fresh entropy rather than reusing an entry: "one code, one
      // room" is an invariant the Kotlin side is allowed to assume absolutely.
      for (let attempt = 0; attempt < MINT_ATTEMPTS; attempt++) {
        const bytes = [...crypto.getRandomValues(new Uint8Array(6))].join(',');
        const result = JSON.parse(
          mintRoomCode(registryJson, bytes, Boolean(body.isPublic), body.hostNickname ?? '',
            body.sourceId ?? '', Date.now()),
        );
        if (!result.error) {
          await this.ctx.storage.put(REGISTRY_KEY, JSON.stringify(result.state));
          return Response.json({ code: result.room.code, roomId: result.room.roomId });
        }
        registryJson = JSON.stringify(result.state);
      }
      return Response.json({ error: 'could not mint a code' }, { status: 503 });
    }

    if (url.pathname === '/resolve') {
      const code = url.searchParams.get('code') ?? '';
      const source = url.searchParams.get('source') ?? '';
      const answer = resolveRoomCodeFor(registryJson, code, source, Date.now());

      // Counting a miss is a write. Forgetting to persist it is how a rate limiter comes to
      // look present and do nothing, so the state comes back with the answer and is stored
      // before the answer is returned.
      const parsed = JSON.parse(answer);
      if (parsed.state) await this.ctx.storage.put('registry', JSON.stringify(parsed.state));

      return new Response(answer, { headers: { 'content-type': 'application/json' } });
    }

    if (url.pathname === '/public') {
      return new Response(listPublicRooms(registryJson, Date.now()), {
        headers: { 'content-type': 'application/json' },
      });
    }

    if (request.method === 'POST' && url.pathname === '/touch') {
      const body = await request.json();
      const now = Date.now();
      const touched = touchRoom(registryJson, body.code ?? '', body.humans ?? 0,
        body.seatsFilled ?? 0, body.startsAtEpochMs ?? 0, now);
      await this.ctx.storage.put(REGISTRY_KEY, touched);

      // How many people are on the service, written at the moment it changed.
      //
      // Every arrival and departure lands here, and a maximum is always attained at a change —
      // so `max(humans)` over a window is exact without a timer waking a Durable Object 1,440
      // times a day to report that nobody is playing. `clientEventPoint` is the same builder
      // the public endpoint uses: one path from an event name to a data point.
      emit(this.env, clientEventPoint(playersLiveEvent(touched, now)), this.ctx);
      return Response.json({ ok: true });
    }

    if (request.method === 'POST' && url.pathname === '/forget') {
      // From the body, like /touch beside it — the caller sends { code } and always has.
      // This used to read the query string, so every forget a dying room ever sent removed
      // the room whose code is the empty string: nothing, answered { ok: true }. The row
      // outlived its room indefinitely, which is how three ghost lobbies came to sit on the
      // live public list for hours. Hence the refusal below rather than a default: a code
      // the registry could never have issued is a caller bug, and answering it with success
      // is exactly the silence that let the mismatch ship.
      const body = await request.json().catch(() => ({}));
      const code = String(body.code ?? '');
      if (!looksLikeRoomCode(code)) {
        return Response.json({ error: 'forget needs a code in the body' }, { status: 400 });
      }
      await this.ctx.storage.put(REGISTRY_KEY, forgetRoom(registryJson, code));
      return Response.json({ ok: true });
    }

    if (url.pathname === '/size') {
      return Response.json({ size: registrySize(registryJson) });
    }

    return new Response('not found', { status: 404 });
  }
}

export class Room {
  constructor(ctx, env) {
    this.ctx = ctx;
    this.env = env;
  }

  /**
   * Emits one room event, carrying what this invocation cost.
   *
   * The cost is the whole reason the room reports rather than an estimate being made later: a
   * Durable Object gets 30 s of CPU per request and spends most of it on MCTS, and
   * `PLATFORM-GATE.md` measured exactly one worst case. `#requests` counts what this instance
   * has served since it woke, so a query can divide one by the other and get the cost of a
   * room rather than of a request.
   *
   * Absent-safe through `emit`, so a room with no binding plays identically and says nothing.
   */
  #emit(build) {
    this.#requests += 1;
    const wallMs = Date.now() - (this.#awokeAt ??= Date.now());
    emit(this.env, build(wallMs, this.#requests), this.ctx);
  }

  #requests = 0;

  #awokeAt = undefined;

  /**
   * Watches one request's before and after, and says what changed.
   *
   * Rounds and phases are derived by comparing the two states rather than by each call site
   * remembering to report — which is what keeps a new entry point from silently stopping the
   * counts. `#fileRecording` already works this way and for the same reason.
   */
  #observe(beforeJson, afterState) {
    const before = JSON.parse(beforeJson);
    const humans = afterState.seats.filter((seat) => seat.tokenHash != null).length;
    const bots = afterState.seats.filter((seat) => seat.isBot).length;

    if (before.session.rounds.length < afterState.session.rounds.length) {
      const round = afterState.session.rounds[afterState.session.rounds.length - 1];
      // All three derived from what the room already knows, rather than reported by anybody:
      // the round's slice of the log, the deal time, and who the points went to. A caller
      // whose points are positive took the +3, which is the definition in VINTO_RULES.md.
      const actions = Math.max(0, before.log.length - before.roundStartLogIndex);
      const dealtAt = before.roundStartedAtEpochMs;
      const callerWon = round?.vintoCallerId != null && (round.points?.[round.vintoCallerId] ?? 0) > 0;
      this.#emit((wallMs, requests) => roundEndPoint(
        actions,
        Number.isFinite(dealtAt) ? Date.now() - dealtAt : 0,
        round?.vintoCallerId ? 'VINTO_CALLED' : 'DECK_EXHAUSTED',
        callerWon,
        wallMs,
        requests,
      ));
    }

    if (before.phase !== 'PLAYING' && afterState.phase === 'PLAYING') {
      this.#emit((wallMs, requests) => roundStartPoint(
        humans,
        bots,
        afterState.session.rounds.length + 1,
        wallMs,
        requests,
      ));
    }

    if (before.phase !== 'FINISHED' && afterState.phase === 'FINISHED') {
      this.#emit((wallMs, requests) => sessionEndedPoint(
        humans >= 2 ? 'PLAYED_OUT' : 'TOO_FEW_HUMANS',
        afterState.session.rounds.length,
        // The session clock runs from the first deal for SESSION_MS, so its start is the
        // deadline minus that span — there is no separate start field to read.
        Number.isFinite(afterState.session.endsAtEpochMs)
          ? Math.max(0, SESSION_SPAN_MS - (afterState.session.endsAtEpochMs - Date.now()))
          : 0,
        wallMs,
        requests,
      ));
    }

    // A bot sitting where a human's token still is means the grace period expired and the
    // seat was played rather than held. That is the one takeover worth counting.
    const tookOver = afterState.seats.filter((seat) => seat.isBot && seat.tokenHash != null).length;
    const wasTakenOver = before.seats.filter((seat) => seat.isBot && seat.tokenHash != null).length;
    if (tookOver > wasTakenOver) {
      this.#emit((wallMs, requests) => botTookOverPoint(humans, wallMs, requests));
    }
  }

  async #load(roomId, difficulty = 'moderate') {
    const stored = await this.ctx.storage.get(ROOM_KEY);
    if (stored) return stored;

    // The seed is the server's, always (design R9). It used to come off the query string,
    // which let a client reload until it liked its hand. TEST_SEED exists so the gate
    // harnesses stay deterministic; it is an environment variable, never a request.
    const seed = this.env.TEST_SEED
      ? Number(this.env.TEST_SEED)
      : crypto.getRandomValues(new Uint32Array(1))[0];

    const fresh = newRoom(roomId, seed, difficulty, Date.now());
    await this.ctx.storage.put(ROOM_KEY, fresh);
    return fresh;
  }

  /**
   * What one seat is allowed to see.
   *
   * Never the room state: that holds every hand. Everything sent to a client goes through
   * the Kotlin projection, which replaces cards the seat may not see with a token carrying
   * nothing at all — not even an id, since a card id spells out its rank.
   */
  /**
   * Seats as everybody else may see them.
   *
   * `tokenHash` is not a secret in the way the token is, but it is a credential's shadow and
   * it has no business on the wire. Stripping it in one place beats remembering to per
   * message type.
   */
  #publicSeats(state) {
    return state.seats.map((seat) => ({
      index: seat.index,
      playerId: seat.playerId,
      // The whole profile, not a nickname picked out of it: whatever is added there next is
      // display-only by construction, so it can travel without a decision each time.
      profile: seat.profile,
      ownerId: seat.ownerId,
      occupied: seat.tokenHash !== null,
    }));
  }

  #viewFor(stateJson, seat) {
    const result = JSON.parse(viewForSeat(stateJson, seat, Date.now()));
    return result.view ?? null;
  }

  /** Seats as everybody else may see them, with the lobby's own occupancy. */

  /**
   * Stores the room and keeps the alarm in step with it.
   *
   * One function rather than two calls, because the failure it prevents is invisible: a
   * transition that writes `startsAtEpochMs` and forgets to schedule leaves a countdown that
   * never fires, and a lobby that sits there forever looks exactly like a slow one.
   */
  async #save(stateJson) {
    await this.ctx.storage.put(ROOM_KEY, stateJson);

    // One alarm, five possible deadlines. The room works out which is soonest; scheduling it
    // here rather than at each call site is what stops a transition writing a deadline and
    // forgetting to wake for it — a failure that looks like a slow lobby, not a broken one.
    // The room works out which of its five deadlines is soonest. Computing that here instead
    // would mean the same rule in two languages, and the symptom of drift would be an alarm
    // at the wrong time — which looks like nothing at all until a room fails to clean up.
    const at = nextAlarmAt(stateJson);
    if (at > 0) await this.ctx.storage.setAlarm(at);
    else await this.ctx.storage.deleteAlarm();
  }

  /** Seats with a socket open, which is what every deadline is computed from. */
  #connectedSeats() {
    return this.ctx.getWebSockets()
      .map((socket) => (socket.deserializeAttachment() ?? {}).seat)
      .filter((seat) => seat !== null && seat !== undefined);
  }

  /**
   * Files the just-finished round's recording, if this request finished one.
   *
   * Detected by the session growing a round between the state a request read and the state
   * it produced, which makes the write once-per-round however the round ended — a player's
   * last action or the buzzer's alarm. Stored under its round number, so a room's rounds
   * are fetchable individually for as long as the room lives; `recordedAt` is stamped here
   * because this is where the platform's clock lives, and it is informational only.
   */
  async #fileRecording(beforeJson, afterState) {
    const before = JSON.parse(beforeJson).session.rounds.length;
    const after = afterState.session.rounds.length;
    if (after <= before) return;

    const result = JSON.parse(
      roundRecording(JSON.stringify(afterState), new Date().toISOString()),
    );
    if (result.recording) {
      await this.ctx.storage.put(`recording:${after}`, JSON.stringify(result.recording));
      await this.#archive(result.recording, after);
    }
  }

  /**
   * Puts a round somewhere it outlives this room.
   *
   * The copy above is in the object's own storage, which `deleteAll()` takes with the room —
   * two minutes after the last person leaves. That is long enough to fetch a recording you
   * already knew you wanted and no use at all for the question people actually ask, which
   * arrives days later and names a time rather than a room.
   *
   * So the key is the clock: `2026/09/08/22/S3C9Z6-3.json`, which makes a time range a prefix
   * list. The hour is in the path because that is the coarsest bucket somebody describing
   * "Tuesday evening" can be held to; the room code and round make it unique, and the code is
   * in the *object* rather than only in the metadata so a listing is readable on its own.
   *
   * Absent-safe and failure-safe, in that order. No bucket bound and nothing is archived;
   * a bucket that refuses a write must never take a game down with it, so the write is tried,
   * reported and dropped — the same rule `#tellRegistry` follows for the registry.
   */
  async #archive(recording, round) {
    if (!this.env.ARCHIVE) return;

    const code = recording.meta?.label?.split(' ')[0]?.replace(/^room-/, '') ?? 'unknown';
    const now = new Date();
    const stamp = [
      now.getUTCFullYear(),
      String(now.getUTCMonth() + 1).padStart(2, '0'),
      String(now.getUTCDate()).padStart(2, '0'),
      String(now.getUTCHours()).padStart(2, '0'),
    ].join('/');

    const at = `${stamp}/${code}-${round}.json`;
    // Enough to answer "which of these is the one" from a listing, without opening any of
    // them. The nicknames are minted rather than typed (`looksMinted` at the room's door),
    // so nothing here is a name anybody chose for themselves.
    const about = {
      at,
      room: code,
      round: String(round),
      gameId: recording.initialState?.gameId ?? '',
      seats: String(recording.initialState?.players?.length ?? 0),
      actions: String(recording.actions?.length ?? 0),
    };

    try {
      await this.env.ARCHIVE.put(at, JSON.stringify(recording), { customMetadata: about });

      // A pointer, so a crash report's `gameId` is one lookup rather than a scan. Empty, with
      // everything in its metadata: the round itself is 140 KB at worst and there is no reason
      // to keep two of it. It expires on the same bucket rule the round does.
      if (about.gameId) {
        await this.env.ARCHIVE.put(`by-game/${about.gameId}/${code}-${round}`, '', {
          customMetadata: about,
        });
      }
    } catch (error) {
      reportError(this.env, error, { surface: 'room-archive' });
    }
  }

  /**
   * Archives the round a dying room still had on the table, if it had one.
   *
   * Filed under the round it *would* have been — `session.rounds.length + 1` — so an abandoned
   * third round does not overwrite the second, and the label the recording carries already says
   * it is unfinished.
   */
  async #archiveAbandoned(stateJson) {
    if (!this.env.ARCHIVE) return;

    const state = JSON.parse(stateJson);
    if (!state.game || !state.roundInitial) return;

    const result = JSON.parse(roundRecording(stateJson, new Date().toISOString()));
    if (result.recording) await this.#archive(result.recording, state.session.rounds.length + 1);
  }

  /** Recomputes the deadlines from who is actually here, and reschedules. */
  async #refreshPresence(stateJson) {
    const result = JSON.parse(
      updatePresence(stateJson, this.#connectedSeats().join(','), Date.now()),
    );
    const nextJson = JSON.stringify(result.state);
    await this.#save(nextJson);
    return nextJson;
  }

  /** Tells the registry what a lobby browser would want to know, and forgets a dead room. */
  async #tellRegistry(path, body) {
    try {
      const registry = this.env.REGISTRY.get(this.env.REGISTRY.idFromName('registry'));
      const answer = await registry.fetch(new Request(`https://registry${path}`, {
        method: 'POST',
        body: JSON.stringify(body),
      }));
      // A refusal is a bug in this conversation, not in the registry — the two sides have
      // disagreed about the message. Reported rather than thrown: the room must survive it
      // (the registry's own lease hides and sweeps whatever this failed to remove), but the
      // last such disagreement went unseen for as long as nothing looked.
      if (!answer.ok) {
        reportError(this.env, new Error(`registry ${path} answered ${answer.status}`), {
          surface: 'room-registry',
        });
      }
    } catch {
      // A registry that is briefly unreachable must not take a room down with it. The public
      // list going stale is recoverable; a game dying because a listing failed is not.
    }
  }

  /**
   * The countdown expiring.
   *
   * This is why the deadline is an alarm and not a `setTimeout`: a lobby with nobody typing is
   * precisely when the object is evicted, and an in-memory timer would go with it.
   */
  async alarm() {
    const stateJson = await this.ctx.storage.get(ROOM_KEY);
    if (!stateJson) return;

    try {
      return await this.#onAlarm(stateJson);
    } catch (error) {
      // An alarm has no socket to answer and no request to fail, so a throw here is the one
      // failure mode that is completely silent: the buzzer simply never rings again. Reported
      // with where the room was, then rethrown, so nothing about the runtime's own handling
      // changes — this only makes the failure visible.
      this.#report(error, stateJson, 'room-alarm');
      throw error;
    }
  }

  /**
   * Reports a failure with the room's position in the game, and never lets the reporting
   * become the failure. `roomContext` is tolerant of unparsed state; this is tolerant of
   * everything else, because a thrown reporter on an error path loses the error it came for.
   */
  #report(error, stateJson, surface) {
    try {
      let state = null;
      try {
        state = JSON.parse(stateJson);
      } catch {
        // Unparsable state is itself worth knowing; report it without the context.
      }
      const sent = reportError(this.env, error, roomContext(state, surface));
      if (sent && this.ctx?.waitUntil) this.ctx.waitUntil(sent);
    } catch {
      // Nothing left to do but not make it worse.
    }
  }

  async #onAlarm(stateJson) {
    // The room decides what was due — and builds the messages its outcome calls for, per
    // seat, with per-event views (see shared/room/Envelopes.kt). It is deliberately not told
    // which alarm fired, because after an eviction, or a late wake, more than one deadline
    // may have passed.
    const result = JSON.parse(alarmEnvelopes(stateJson, Date.now()));

    if (result.deleted) {
      const code = JSON.parse(stateJson).roomId.replace(/^room-/, '');

      // The round nobody scored, kept before the storage goes.
      //
      // A room dies with a game on the table more often than it dies cleanly: the buzzer cuts
      // a round that had no Vinto in it, the last person closes a tab, an app crashes and
      // nobody comes back. Every one of those used to leave nothing at all — and they are
      // exactly the rounds a report is about, because a round that played out to scoring is a
      // round that went fine. `roundRecording` builds one for a game in progress now, so the
      // only thing left to do is put it somewhere before `deleteAll()` takes it.
      await this.#archiveAbandoned(stateJson);

      await this.#tellRegistry('/forget', { code });
      this.#broadcast({ type: 'closed', reason: 'the room ended' });
      for (const socket of this.ctx.getWebSockets()) {
        try { socket.close(1000, 'room closed'); } catch { /* already gone */ }
      }
      await this.ctx.storage.deleteAll();
      return;
    }

    await this.#save(JSON.stringify(result.state));
    await this.#fileRecording(stateJson, result.state);
    // Every wake renews the room's lease on its registry row. The lease is what lets the
    // registry treat silence as death, and a live room's deadlines are never further apart
    // than the lease is long — but only because this line makes every one of them speak.
    await this.#reflectInRegistry(JSON.stringify(result.state));
    this.#observe(stateJson, result.state);

    // A lobby that got a seat back has changed for everyone looking at it, and there are no
    // per-seat messages to carry it: before the deal the seats ARE the lobby. Without this the
    // chair stays drawn as taken until something else happens to broadcast one.
    if (result.gaveBack.length > 0) {
      this.#broadcastLobby(JSON.stringify(result.state));
    }

    // Anything the alarm produced messages for — a deal, a takeover's moves, a pacing
    // expiry's — goes out; the room decided what, this layer only delivers.
    if (Object.keys(result.messages).length > 0) {
      return this.#sendPrebuilt(result.messages);
    }

    if (result.state.phase === 'FINISHED') {
      return this.#broadcast({ type: 'ended', reason: 'not enough players' });
    }

    return undefined;
  }

  /** The lobby as everyone in it sees it: seats and a countdown, never hands or hashes. */
  #broadcastLobby(stateJson) {
    const view = JSON.parse(lobbyView(stateJson, Date.now()));
    this.#broadcast({ type: 'lobby', lobby: view });
  }

  async fetch(request) {
    const url = new URL(request.url);

    // Replay runs HERE rather than in the Worker's own fetch handler, and the reason is a
    // hard platform limit rather than tidiness: a plain Worker gets ~10 ms of CPU per
    // invocation on the free plan, while a Durable Object gets 30 s per request. Replaying
    // one game costs ~250 ms, so in the Worker it exceeded the limit and Cloudflare returned
    // `error code: 1102`.
    //
    // It passed locally and it passed as single requests. `wrangler dev` enforces no CPU
    // limit at all, and in production the limit is applied on a rolling average, so spaced
    // requests slip through while a tight loop does not — which is exactly the shape of bug
    // that only a real deployment under real load will show you.
    if (url.pathname === '/replay') {
      return new Response(replayRecordingJson(await request.text()), {
        headers: { 'content-type': 'application/json' },
      });
    }

    // The gate sits ABOVE everything else for a reason found on the first real deployment:
    // the state endpoint below calls #load, which CREATES the Durable Object and writes it to
    // storage. Reachable publicly, that let any stranger conjure an unbounded number of rooms
    // out of query strings — each one storage and row writes against the free-tier budget in
    // D9 — and read them back.
    //
    // Locally that was an inspection aid for the 2a.3 harness and entirely reasonable. The
    // difference is only that one of them is on the internet, which is exactly the class of
    // thing a deployment tells you and a local run cannot.
    //
    // The room now runs the real engine: ActionValidator on every action, the seat boundary
    // above it, per-seat redacted views out, and bots server-side. Opening it is still a
    // deliberate act — set ROOM_OPEN="true" — because a room that anyone can create is a
    // resource question rather than a correctness one, and that decision is the operator's.
    if (this.env.ROOM_OPEN !== 'true') {
      return new Response(
        'The room is closed. Set ROOM_OPEN="true" to open it. ' +
          'POST /replay to exercise the engine.',
        { status: 503, headers: { 'content-type': 'text/plain' } },
      );
    }

    const roomId = url.searchParams.get('room') ?? 'default';

    // A finished round's recording, by round number: the GameRecording document /replay
    // verifies, written when the round was filed. Only ever a round that has ended — every
    // hand in it was already turned face-up by scoring.
    const wantedRecording = url.searchParams.get('recording');
    if (wantedRecording && request.headers.get('Upgrade') !== 'websocket') {
      const stored = await this.ctx.storage.get(`recording:${Number(wantedRecording)}`);
      if (!stored) return new Response('no such recording', { status: 404 });
      return new Response(stored, { headers: { 'content-type': 'application/json' } });
    }

    // A plain GET reports room state — for the harness, and **for nobody else**.
    //
    // This is `RoomState` itself, which ARCHITECTURE.md §5 says is not the wire: it carries the
    // seats' token hashes and, once the round is dealt, every player's hand. It was served to
    // anyone who asked, with no credential of any kind, keyed only on a room code — and a room
    // code is not a secret. It is shared in an invitation, read aloud over the phone, and
    // published outright in the room list. So "knows the code" was "may read every hand", which
    // is both a disclosure and a way to cheat at the game.
    //
    // It exists because two gates need the object's *insides* — `gate-two-clients` asserts on
    // `tokenHash` and on the dealt game to prove state survived an eviction — so a redacted
    // projection cannot serve them and the door has to stay. What it now needs is a secret that
    // production does not have: `ROOM_DEBUG_KEY` is set with `--var` for `wrangler dev` and is
    // never set on a deployment, so on the live room this branch cannot be entered at all.
    //
    // A 404 rather than a 401, the same answer an unknown room code gets and the same rule the
    // dashboard follows: a service that says "you need a key" has told a stranger there is
    // something here worth having a key for.
    if (request.headers.get('Upgrade') !== 'websocket') {
      const key = this.env?.ROOM_DEBUG_KEY;
      if (!key || !keyMatches(request.headers.get('x-room-debug'), key)) {
        return new Response('not found', { status: 404 });
      }
      const stateJson = await this.#load(roomId);
      return new Response(stateJson, {
        headers: { 'content-type': 'application/json' },
      });
    }

    await this.#load(roomId);

    // A room is four people. Sockets beyond that are not players, and each one is memory the
    // object carries for as long as it lives.
    if (this.ctx.getWebSockets().length >= MAX_SOCKETS_PER_ROOM) {
      return new Response('too many connections to this room', { status: 429 });
    }

    const pair = new WebSocketPair();
    const [client, server] = Object.values(pair);

    // acceptWebSocket (rather than server.accept()) is what allows the object to be
    // evicted while the socket stays open — the hibernation API.
    this.ctx.acceptWebSocket(server);
    server.serializeAttachment({ seat: null, token: null });

    return new Response(null, { status: 101, webSocket: client });
  }

  async webSocketMessage(ws, raw) {
    // Checked before parsing, not after. Parsing is the cost being avoided, so measuring it
    // first and refusing second would pay for exactly what the cap exists to refuse.
    if (typeof raw === 'string' && raw.length > MAX_MESSAGE_BYTES) {
      return ws.send(JSON.stringify({ type: 'error', message: 'message too large' }));
    }

    let msg;
    try {
      msg = JSON.parse(raw);
    } catch {
      return ws.send(JSON.stringify({ type: 'error', message: 'malformed json' }));
    }

    const stateJson = await this.ctx.storage.get(ROOM_KEY);
    if (!stateJson) {
      return ws.send(JSON.stringify({ type: 'error', message: 'room not initialised' }));
    }

    try {
      return await this.#onMessage(ws, msg, stateJson);
    } catch (error) {
      // A throw here reaches the runtime and closes the socket, and the player sees the game
      // stop. Without this the report says only that a room socket failed; with it, it says
      // which deal, which round, and how many actions in — which is the address of a stored
      // recording (`recording:<round>`) and an offset into it. Rethrown, so the runtime does
      // exactly what it did before.
      this.#report(error, stateJson, 'room-socket');
      throw error;
    }
  }

  async #onMessage(ws, msg, stateJson) {
    switch (msg.type) {
      case 'join': {
        // A token in the message means "I already have a seat here"; no token means "give
        // me one". Either way the seat comes back from the room, never from the client.
        const token = msg.token ?? mintToken();
        // A join without a number is a build from before the number existed: protocol 1.
        const protocol = Number.isInteger(msg.protocol) ? msg.protocol : 1;
        // The face travels with the name and is not checked: a seed names some mark whatever
        // it is, so unlike a nickname there is nothing here to sanitise. A client older than
        // protocol 3 sends none of these and lands on the defaults.
        const result = JSON.parse(
          joinRoom(
            stateJson,
            token,
            msg.nickname ?? '',
            Date.now(),
            protocol,
            msg.avatarKind ?? 0,
            msg.avatarSeed ?? 0,
            msg.avatarGround ?? 0,
          ),
        );
        if (result.error) {
          // A refusal the core worded as wire messages — the floor's, which is a notice and then
          // the error, in that order — is sent as it stands. Every other refusal is one error.
          if (result.refusal?.length) {
            for (const said of result.refusal) ws.send(said);
            return;
          }
          const refusal = { type: 'error', message: result.error };
          if (result.code) refusal.code = result.code;
          return ws.send(JSON.stringify(refusal));
        }
        // A seated build the room would rather see updated is told so once, after it is in.
        // Sent after the joined envelope below, so the screen exists to show it.
        const advice = result.advice
          ? JSON.stringify({
            type: 'notice',
            code: result.advice,
            severity: 'warning',
            message: 'A newer version of the game is available. Update it from the store when you can.',
          })
          : null;
        await this.#save(JSON.stringify(result.state));
        const savedJson = JSON.stringify(result.state);
        ws.serializeAttachment({ seat: result.seat, token });

        // A token that was already seated is somebody coming back, not a new player — the
        // difference matters, because one is the funnel working and the other is it failing.
        const returning = msg.token != null;
        const seatedHumans = result.state.seats.filter((s2) => s2.tokenHash != null).length;
        const seatedBots = result.state.seats.filter((s2) => s2.isBot).length;
        if (returning) {
          this.#emit((wallMs, requests) => reconnectedPoint(0, wallMs, requests));
        } else {
          this.#emit((wallMs, requests) => seatFilledPoint(
            seatedHumans, seatedBots, false, wallMs, requests,
          ));
          // How this person is playing, counted once when they arrive and never for a bot.
          // `clientJoinedPoint` answers null for a platform or a language it does not know, and
          // `#emit` treats null as nothing to write — so an old build, or one sending rubbish,
          // is simply not counted rather than putting free text in the store.
          this.#emit((wallMs, requests) => clientJoinedPoint(
            msg.platform ?? null, msg.locale ?? null, msg.build ?? 0, wallMs, requests,
          ));
        }

        // The one and only message that carries the raw token. It goes to this socket alone;
        // #sendPrebuilt and #broadcast never see it, and no view contains it.
        // In a lobby there is no game and therefore no view — `#viewFor` returns null and
        // the client gets the lobby instead. Sending a made-up empty view would be worse
        // than sending none: the client could not tell "not dealt" from "dealt, nothing to
        // see", and those need different screens.
        ws.send(JSON.stringify({
          type: 'joined',
          seat: result.seat,
          token,
          seats: this.#publicSeats(result.state),
          nextIndex: result.state.log.length,
          lobby: JSON.parse(lobbyView(savedJson, Date.now())),
          view: this.#viewFor(savedJson, result.seat),
          // The coalition's shared plan, so an app restarted mid-final-round lands on the
          // present board. Room state serialised by the same Kotlin the client decodes with,
          // so it is passed through untouched; absent when none stands.
          plan: result.state.plan ?? undefined,
          protocol: protocolVersion(),
        }));
        if (advice) ws.send(advice);
        // A socket arriving cancels a grace and may cancel the lonely clock, so presence is
        // recomputed here rather than only on disconnect.
        const withPresence = await this.#refreshPresence(savedJson);
        await this.#reflectInRegistry(withPresence);
        return this.#broadcastLobby(withPresence);
      }

      // --- lobby seat management (design R2a) ---------------------------------------------
      //
      // Any seated player, not only whoever made the room. The countdown is what keeps that
      // safe: adding a bot is a proposal that stands for ten seconds, not a decision.
      // Agreeing to another round. Every connected human has to; the last to say so deals it.
      case 'next-round': {
        const token = msg.token ?? (ws.deserializeAttachment() ?? {}).token;
        if (!token) {
          return ws.send(JSON.stringify({ type: 'error', message: 'join before agreeing' }));
        }
        const result = JSON.parse(readyEnvelopes(stateJson, token, Date.now()));
        if (result.error) {
          return ws.send(JSON.stringify({ type: 'error', message: result.error }));
        }
        await this.#save(JSON.stringify(result.state));
        return this.#sendPrebuilt(result.messages);
      }

      // More time on the open toss-in window, asked by whoever it is waiting on. The room
      // decides whether to grant it; a granted extension reaches every seat as an empty
      // `events` message whose view carries the refreshed countdown, and `#save` re-arms
      // the alarm from the moved deadline.
      case 'more-time': {
        const token = msg.token ?? (ws.deserializeAttachment() ?? {}).token;
        if (!token) {
          return ws.send(JSON.stringify({ type: 'error', message: 'join before asking for time' }));
        }
        const result = JSON.parse(moreTimeEnvelopes(stateJson, token, Date.now()));
        if (result.error) {
          return ws.send(JSON.stringify({ type: 'error', message: result.error }));
        }
        await this.#save(JSON.stringify(result.state));
        return this.#sendPrebuilt(result.messages);
      }

      // Giving the seat up for good, which a closed socket deliberately does not do — the room
      // cannot tell one from a tunnel, so it holds the seat unless it is told. Same tail as the
      // bot cases: the seat freed, the registry told, and the lobby rebroadcast, because every
      // client already listens for that and nothing new needs to come back for a leave.
      case 'leave': {
        const token = msg.token ?? (ws.deserializeAttachment() ?? {}).token;
        if (!token) {
          return ws.send(JSON.stringify({ type: 'error', message: 'join before leaving' }));
        }

        const result = JSON.parse(leaveRoom(stateJson, token, Date.now()));
        if (result.error) {
          return ws.send(JSON.stringify({ type: 'error', message: result.error }));
        }

        const leftJson = JSON.stringify(result.state);
        await this.#save(leftJson);
        await this.#reflectInRegistry(leftJson);
        return this.#broadcastLobby(leftJson);
      }

      case 'add-bot':
      case 'remove-bot': {
        const token = msg.token ?? (ws.deserializeAttachment() ?? {}).token;
        if (!token) {
          return ws.send(JSON.stringify({ type: 'error', message: 'join before changing seats' }));
        }

        const result = JSON.parse(
          msg.type === 'add-bot'
            ? addBot(stateJson, token, Date.now())
            : removeBot(stateJson, token, msg.seat ?? -1, Date.now()),
        );
        if (result.error) {
          return ws.send(JSON.stringify({ type: 'error', message: result.error }));
        }

        const nextJson = JSON.stringify(result.state);
        await this.#save(nextJson);
        await this.#reflectInRegistry(nextJson);
        return this.#broadcastLobby(nextJson);
      }

      case 'action': {
        // The token, not the socket's memory of a seat, is what authorises this. An
        // attachment is state the room set; a token is a claim the client has to keep
        // making, and the room re-checks it every single time.
        const token = msg.token ?? (ws.deserializeAttachment() ?? {}).token;
        if (!token) {
          return ws.send(JSON.stringify({ type: 'error', message: 'join before acting' }));
        }
        const result = JSON.parse(
          applyActionEnvelopes(stateJson, token, JSON.stringify(msg.action ?? {}), Date.now()),
        );
        if (result.error) {
          // A throttled action still costs a storage write, because the budget it spent has
          // to be remembered — an in-memory bucket would refill on every eviction, which is
          // exactly when a flood is cheapest to run.
          if (result.retryAfterMs) await this.#save(JSON.stringify(result.state));
          return ws.send(JSON.stringify({
            type: 'error',
            message: result.error,
            retryAfterMs: result.retryAfterMs ?? undefined,
          }));
        }
        await this.#save(JSON.stringify(result.state));
        await this.#fileRecording(stateJson, result.state);
        this.#observe(stateJson, result.state);

        // Every socket sees every accepted action, the caller included — the server is
        // authoritative, so clients never apply an action optimistically. The bots' moves
        // arrive in the same batch, so one send answers "what happened because of that".
        //
        // The view is per-seat — per *event*, now — and so cannot be broadcast as one
        // message. The messages arrive prebuilt from Kotlin, one per seat, already redacted;
        // this layer looks up the socket's seat and sends the string as-is.
        return this.#sendPrebuilt(result.messages);
      }

      case 'done-conferring': {
        // The coalition's window closes the moment every connected member has said so. It
        // touches no game state of its own, but closing it releases the seats it was holding,
        // so the answer carries whatever the bots then played.
        const token = msg.token ?? (ws.deserializeAttachment() ?? {}).token;
        if (!token) {
          return ws.send(JSON.stringify({ type: 'error', message: 'join before conferring' }));
        }
        const done = JSON.parse(doneConferringEnvelopes(stateJson, token, Date.now()));
        if (done.error) {
          return ws.send(JSON.stringify({ type: 'error', message: done.error }));
        }
        await this.#save(JSON.stringify(done.state));
        await this.#fileRecording(stateJson, done.state);
        this.#observe(stateJson, done.state);
        return this.#sendPrebuilt(done.messages);
      }

      case 'say': {
        // Table talk. Checked like an action — the token names the seat, and the seat may
        // only speak as itself — and charged to the same budget, because a sentence is
        // broadcast to every socket and an uncapped one is a flood with extra steps. It
        // touches no game state, so there is nothing to record and nothing to observe.
        const token = msg.token ?? (ws.deserializeAttachment() ?? {}).token;
        if (!token) {
          return ws.send(JSON.stringify({ type: 'error', message: 'join before talking' }));
        }
        const spoken = JSON.parse(
          sayEnvelopes(stateJson, token, JSON.stringify(msg.talk ?? {}), Date.now()),
        );
        if (spoken.error) {
          if (spoken.retryAfterMs) await this.#save(JSON.stringify(spoken.state));
          return ws.send(JSON.stringify({
            type: 'error',
            message: spoken.error,
            retryAfterMs: spoken.retryAfterMs ?? undefined,
          }));
        }
        // The budget it spent has to be remembered, so this saves even though no game moved.
        await this.#save(JSON.stringify(spoken.state));
        return this.#sendPrebuilt(spoken.messages);
      }

      case 'edit-plan': {
        // One part of the coalition's shared plan. Checked like talk — the token names the
        // seat, the caller and a locked lane are refused — and charged to the same budget,
        // because the board goes back to every socket. It touches no game state, so there is
        // nothing to record; the state is saved for the plan and the budget it spent.
        const token = msg.token ?? (ws.deserializeAttachment() ?? {}).token;
        if (!token) {
          return ws.send(JSON.stringify({ type: 'error', message: 'join before planning' }));
        }
        const planned = JSON.parse(
          editPlanEnvelopes(stateJson, token, JSON.stringify(msg.edit ?? {}), Date.now()),
        );
        if (planned.error) {
          if (planned.retryAfterMs) await this.#save(JSON.stringify(planned.state));
          return ws.send(JSON.stringify({
            type: 'error',
            message: planned.error,
            retryAfterMs: planned.retryAfterMs ?? undefined,
          }));
        }
        await this.#save(JSON.stringify(planned.state));
        return this.#sendPrebuilt(planned.messages);
      }

      case 'agree-plan': {
        // Yes or no to the plan as a whole. A yes is also "done conferring", so the last one
        // may close the window and release the seats it was holding — which is why the answer
        // can carry moves, and why it is filed and observed like a closing.
        const token = msg.token ?? (ws.deserializeAttachment() ?? {}).token;
        if (!token) {
          return ws.send(JSON.stringify({ type: 'error', message: 'join before agreeing' }));
        }
        const agreed = JSON.parse(agreePlanEnvelopes(stateJson, token, msg.agree === true, Date.now()));
        if (agreed.error) {
          return ws.send(JSON.stringify({ type: 'error', message: agreed.error }));
        }
        await this.#save(JSON.stringify(agreed.state));
        await this.#fileRecording(stateJson, agreed.state);
        this.#observe(stateJson, agreed.state);
        return this.#sendPrebuilt(agreed.messages);
      }

      case 'resync': {
        // The seat rides on the socket, set at join; a socket that never joined syncs the
        // public log with no view (seat -1).
        const { seat } = ws.deserializeAttachment() ?? {};
        return ws.send(syncEnvelope(stateJson, seat ?? -1, msg.sinceIndex ?? 0, Date.now()));
      }

      default:
        return ws.send(JSON.stringify({ type: 'error', message: `unknown type ${msg.type}` }));
    }
  }

  /**
   * Sends each socket the message Kotlin built for its seat, verbatim.
   *
   * A plain broadcast cannot carry a view: two seats are entitled to different cards, and
   * one shared payload would have to be the union of both. The per-seat messages arrive
   * prebuilt from `shared/room/Envelopes.kt` — one serializer on both ends of the wire —
   * and this layer never parses what it relays.
   */
  #sendPrebuilt(messages) {
    for (const socket of this.ctx.getWebSockets()) {
      const { seat } = socket.deserializeAttachment() ?? {};
      if (seat === null || seat === undefined) continue;
      const payload = messages[seat];
      if (!payload) continue;
      try {
        socket.send(payload);
      } catch {
        // A socket that has gone away is not an error worth failing the action over.
      }
    }
  }

  /**
   * Tells the registry what a lobby browser wants: how full, and how soon it starts.
   *
   * On transitions rather than on a timer, so the write count is bounded by play. A private
   * room is touched too — the registry knows about it either way, and branching here would be
   * one more thing to get wrong for no saving.
   */
  async #reflectInRegistry(stateJson) {
    const state = JSON.parse(stateJson);
    await this.#tellRegistry('/touch', {
      code: state.roomId.replace(/^room-/, ''),
      humans: state.seats.filter((s) => s.tokenHash !== null).length,
      seatsFilled: state.seats.filter((s) => s.tokenHash !== null || s.isBot).length,
      startsAtEpochMs: state.startsAtEpochMs ?? 0,
    });
  }

  async webSocketClose(ws, code, reason, wasClean) {
    // The seat is intentionally kept: design D9 has a disconnected human's seat played by a
    // bot after a grace period, and joinRoom is idempotent by *token* so they get it back —
    // and only they can, which is the whole point of R3.
    ws.close(code === 1006 ? 1000 : code, reason);

    // Closing starts the clocks: a grace on this seat, and the lonely clock if the table has
    // dropped below two people. Both are computed from who is left, not from who just went.
    const stateJson = await this.ctx.storage.get(ROOM_KEY);
    if (stateJson) {
      const refreshed = await this.#refreshPresence(stateJson);
      // The registry hears about departures as well as arrivals: without this, a room's
      // listed occupancy froze at whatever the last *join* reported, and its lease was not
      // renewed by anything a leaver did.
      await this.#reflectInRegistry(refreshed);
      const state = JSON.parse(refreshed);
      // `grace: true` because the seat is kept — design D9 hands it to a bot only after the
      // grace period, and the person can still come back to it. A vacancy and a departure
      // are different things and the count should be able to tell them apart.
      this.#emit((wallMs, requests) => seatVacatedPoint(
        state.seats.filter((seat) => seat.tokenHash != null).length,
        state.seats.filter((seat) => seat.isBot).length,
        true,
        wallMs,
        requests,
      ));
      this.#broadcastLobby(refreshed);
    }
  }

  async webSocketError(ws, error) {
    console.error('room socket error', error);
    // Reported as well as logged: a `console.error` in a Durable Object is visible only to
    // somebody already tailing it, which is nobody at three in the morning.
    reportError(this.env, error, { surface: 'room-socket' });
  }

  #broadcast(message, except) {
    const payload = JSON.stringify(message);
    // getWebSockets() is served from the object itself, so it is correct after a resume
    // even though the sockets outlived the previous instance.
    for (const socket of this.ctx.getWebSockets()) {
      if (socket === except) continue;
      try {
        socket.send(payload);
      } catch (err) {
        console.error('broadcast failed', err);
        reportError(this.env, err, { surface: 'room-broadcast' });
      }
    }
  }
}

// The website is a different **origin** from this service — `vinto.kupalinka.app` against
// `vinto-room.kupalinka.app` — so every `fetch` the browser client makes is cross-origin and
// needs this service's permission to be *read*. Without it the browser performs the request,
// receives the answer, and refuses to hand it to the page: `TypeError: Failed to fetch`, with
// no detail, which reaches a player as "No connection to the room service".
//
// It had never come up. Android, the JVM and iOS are not browsers and do not enforce CORS,
// and the browser client had no deployment to be called from until the site went live. The
// first person to open the lobby on the web found it.
//
// **Same-site is not same-origin.** The room deliberately has its own hostname (see
// `wrangler.jsonc`), which keeps it first-party for cookies and CSP — and makes no difference
// whatever to CORS, which compares scheme, host and port exactly.
const SITE_ORIGIN = 'https://vinto.kupalinka.app';

/**
 * Who may read this service's answers.
 *
 * The site itself, and a local dev server. Deliberately not `*`, though it is worth being
 * clear that `*` would not be a vulnerability here: this API carries no cookies and no
 * ambient credentials — a seat is proved by a token in the message, so a hostile page reading
 * a room listing learns exactly what it could have learned by asking from its own server.
 * CORS is not the boundary; `ActionValidator` and the seat token are. Naming the origins
 * anyway costs nothing and keeps the answer to "who is this for" written down.
 */
function allowedOrigin(request) {
  const origin = request.headers.get('origin');
  if (!origin) return null; // not a browser, or a same-origin request: nothing to allow
  if (origin === SITE_ORIGIN) return origin;
  if (/^http:\/\/(localhost|127\.0\.0\.1)(:\d+)?$/.test(origin)) return origin;
  return null;
}

function corsHeaders(request) {
  const origin = allowedOrigin(request);
  if (!origin) return {};
  return {
    'access-control-allow-origin': origin,
    // The answer depends on the request's Origin, so it must not be cached against one and
    // served to another. Cloudflare caches; omitting this is how one visitor's permission
    // becomes every visitor's, or nobody's.
    vary: 'Origin',
  };
}

export default {
  async fetch(request, env, ctx) {
    // Preflight. The calls this client makes today are "simple" ones that do not trigger it —
    // a GET with no custom headers, and a POST whose string body makes the content type
    // `text/plain` — so this is not what was broken. It is here so that the first request to
    // gain a `content-type: application/json` or an auth header does not resurrect the same
    // outage in a form that looks entirely different.
    if (request.method === 'OPTIONS' && request.headers.get('origin')) {
      const allow = corsHeaders(request);
      if (!allow['access-control-allow-origin']) return new Response(null, { status: 403 });
      return new Response(null, {
        status: 204,
        headers: {
          ...allow,
          'access-control-allow-methods': 'GET, POST, OPTIONS',
          'access-control-allow-headers': 'content-type',
          'access-control-max-age': '86400',
        },
      });
    }

    // One place where an unhandled failure becomes a reported one. Without this a bug in any
    // branch below is a 500 with an opaque Cloudflare page, and the only person who knows is
    // the player who hit it.
    try {
      return withCors(await handle(request, env, ctx), request);
    } catch (error) {
      const sent = reportError(env, error, { surface: 'worker' });
      // Handed to the runtime rather than awaited: the response should not wait on telemetry.
      if (sent && ctx?.waitUntil) ctx.waitUntil(sent);
      console.error('worker failed', error);
      return withCors(new Response('something went wrong', { status: 500 }), request);
    }
  },
};

/**
 * The same response, with permission to read it attached.
 *
 * A WebSocket upgrade is returned untouched and this is not a detail: a 101 carries a live
 * `webSocket` on the response object, and copying it through `new Response(...)` both loses
 * that and throws, because 101 is not a status a Response may be constructed with. Sockets do
 * not need it anyway — the browser does not apply CORS to a WebSocket handshake.
 */
function withCors(response, request) {
  if (response.webSocket || response.status === 101) return response;
  const allow = corsHeaders(request);
  if (!allow['access-control-allow-origin']) return response;

  const headers = new Headers(response.headers);
  for (const [name, value] of Object.entries(allow)) headers.set(name, value);
  return new Response(response.body, {
    status: response.status,
    statusText: response.statusText,
    headers,
  });
}

/**
 * Who asked, as an opaque id.
 *
 * The registry enforces a per-source room cap and a per-source guess limit, and never sees an
 * address: hashing here keeps both enforceable without storing anything anybody would mind
 * being stored. Truncated to eight bytes because it is a bucket key, not a credential —
 * collisions cost an unlucky pair of visitors a shared allowance and cost the registry nothing.
 *
 * One function so the two callers cannot drift. They were separate, and only one of them
 * existed: creating a room was attributed and *resolving a code was not*, which is precisely
 * the gap a brute-force scan walks through.
 */
async function sourceIdOf(request) {
  const address = request.headers.get('cf-connecting-ip') ?? 'local';
  const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(address));
  return [...new Uint8Array(digest)].slice(0, 8)
    .map((b) => b.toString(16).padStart(2, '0')).join('');
}

/**
 * Every HTTP route the Worker itself answers.
 *
 * [ctx] rides along only for work that must outlive the response: a Sentry report about a count
 * that could not be written. Optional in the sense that everything works without it — nothing
 * here awaits it — and passed because a promise the runtime is not told about is cancelled when
 * the response is sent, which would make a report of a silent failure silently fail.
 */
async function handle(request, env, ctx) {
    const url = new URL(request.url);

    // Reports what is deployed and what is switched on, so a deployment can be identified
    // without reading its source. `roomOpen` is the answer to "is this thing accepting play
    // yet", which is the question worth being able to ask from outside.
    if (url.pathname === '/health') {
      return Response.json({
        ok: true,
        service: 'vinto-room',
        engine: 'kotlin',
        roomOpen: env.ROOM_OPEN === 'true',
        // Whether this deployment can report a failure at all — the question nobody could ask
        // from outside, and the answer was no for the life of the room. Not the DSN, which is
        // public but is nobody's business here: only whether one is present and parseable.
        reporting: parseDsn(env.SENTRY_DSN) !== null,
      });
    }

    // Volume, before anything expensive happens.
    //
    // Two things sit below this line and both are cheap to ask for and expensive to answer.
    // `POST /replay` runs a whole game through the engine — roughly 250 ms of Durable Object
    // CPU, which is the dimension Cloudflare bills. `GET /rooms` wakes the single registry
    // object, which is single-threaded and shared by every player, so a flood of the request
    // that costs a stranger nothing serialises through the one object everybody needs.
    //
    // The caps elsewhere bound how much abuse can *accumulate* — rooms per source, actions
    // per seat, sockets per room, guesses per address. None of them bounds how fast it can
    // arrive. This does. See `ratelimits` in wrangler.jsonc for the number and why it is a
    // generous one.
    //
    // `/health` is deliberately above it: a liveness answer costs nothing and is the one
    // thing a monitor must always be able to ask, including while something is going wrong.
    //
    // Absent-safe: no binding, no limiting, and every gate script still runs with no account.
    if (env.DOOR) {
      const { success } = await env.DOOR.limit({ key: await sourceIdOf(request) });
      if (!success) {
        return new Response('too many requests', {
          status: 429,
          headers: { 'content-type': 'text/plain', 'retry-after': '60' },
        });
      }
    }

    // Replays a recording through the real Kotlin engine, in the runtime that actually
    // serves it. This is how the engine is verified on a deployment with no UI: POST a
    // GameRecording and get back either ok, or the exact action where it diverged.
    if (url.pathname === '/replay' && request.method === 'POST') {
      const body = await request.text();
      if (body.length > MAX_REPLAY_BYTES) {
        return Response.json(
          { ok: false, error: `recording exceeds ${MAX_REPLAY_BYTES} bytes` },
          { status: 413 },
        );
      }

      // Forwarded to a Durable Object for its CPU budget — see Room.fetch. Sharded across a
      // few objects so a batch of recordings is not serialised through one single-threaded
      // object; they hold no state, so which one answers does not matter.
      const shard = `replay-${Math.floor(Math.random() * REPLAY_SHARDS)}`;
      // Stateless, so a transient failure is retried (durable.mjs).
      return callObject(
        () => env.ROOM.get(env.ROOM.idFromName(shard)),
        () => new Request(request.url, { method: 'POST', body }),
      );
    }

    // --- the registry: everything that creates or finds a room ---------------------------
    //
    // Shut when the room is shut. ROOM_OPEN used to guard only the socket, one layer down in
    // `Room.fetch`, which left a closed deployment still minting codes and still naming its
    // public rooms to anybody who asked: a stranger could write rows into the Registry object
    // and read back who was playing, on a service that answers "roomOpen: false". The caps in
    // `RegistryCore` bound how much of that is possible, and bounded is not the same as
    // refused. The flag means the room service is closed, so it closes the door as well as
    // the table.
    //
    // /health and /replay stay open above this line on purpose: one says whether the thing is
    // alive, the other is a pure function of its own argument that holds and discloses no
    // state.
    // Client events: the small, bounded stream of what the room cannot see — solo play, the
    // lesson, the menu funnel before a room exists, and client-side failures.
    //
    // Above the ROOM_OPEN gate deliberately. A closed deployment still has clients that
    // opened the app and clients that broke, and those are exactly the counts worth having on
    // a day the room is shut. It writes nothing anybody could be identified by, and with no
    // binding it writes nothing at all.
    if (url.pathname === '/e' && request.method === 'POST') {
      const raw = await request.text();
      // Answer 204 whatever happens. A body that is too large, malformed or full of unknown
      // names is dropped in silence: this endpoint is a drain, and an error code would tell a
      // prober which shapes are interesting.
      if (raw.length <= MAX_EVENT_BYTES) {
        const batch = (() => {
          try {
            const parsed = JSON.parse(raw);
            return Array.isArray(parsed) ? parsed.slice(0, MAX_EVENTS_PER_BATCH) : [];
          } catch {
            return [];
          }
        })();

        for (const event of batch) {
          if (!event || !CLIENT_EVENTS.has(event.type)) continue;
          // Built on this side from a name we recognise, never forwarded as the client sent
          // it — so a field nobody declared cannot reach the store, and a client-supplied
          // timestamp cannot be believed.
          emit(env, clientEventPoint(JSON.stringify(event)), ctx);
        }
      }
      return new Response(null, { status: 204 });
    }

    // The counts are DRAWN at `stats.kupalinka.app`, and this Worker only writes them.
    //
    // There is no route here at all now. `emit` above writes to `kupalinka_events`, the portfolio's
    // shared dataset, in a schema that names its own fields (`Analytics.kt`) — so the dashboard
    // compiles this game's published `stats.json` config into queries and draws them, knowing
    // nothing about what a round is. Analytics Engine datasets are account-scoped, which is why
    // this needs no HTTP hop and no key: the binding IS the connection.
    //
    // What used to be here was the whole page — queries, HTML, a pinned chart library — served at
    // `/counts?key=…`. Every game would have needed its own copy of it.

    if (env.ROOM_OPEN !== 'true') {
      return new Response('the room service is closed', {
        status: 503,
        headers: { 'content-type': 'text/plain' },
      });
    }

    const registry = () => env.REGISTRY.get(env.REGISTRY.idFromName('registry'));


    // Creating a room is a POST, and it is the *only* way to bring one into existence.
    if (url.pathname === '/rooms' && request.method === 'POST') {
      const startedAt = Date.now();
      const body = await request.json().catch(() => ({}));

      const sourceId = await sourceIdOf(request);

      const minted = await registry().fetch(
        new Request('https://registry/mint', {
          method: 'POST',
          body: JSON.stringify({ ...body, sourceId }),
        }),
      );
      const answer = await minted.text();

      // Only a room that was actually minted counts. A refusal here is a rate limit or a cap
      // biting, which is a different event and not this one — counting attempts as creations
      // would make the funnel's first step wrong in the flattering direction.
      if (minted.status === 200) {
        const cost = costSince(startedAt);
        emit(
          env,
          roomCreatedPoint(
            body.isPublic === true,
            typeof body.difficulty === 'string' ? body.difficulty : 'moderate',
            cost.wallMs,
            cost.requests,
          ),
          ctx,
        );
      }

      return new Response(answer, {
        status: minted.status,
        headers: { 'content-type': 'application/json' },
      });
    }

    // The public list. Private rooms are simply absent from it; they are reachable by code.
    //
    // `no-store` because this is a room's occupancy a second ago: a cached copy sends people
    // to a table that filled while the answer sat in a proxy, and there is nothing here worth
    // saving anybody a round trip for.
    if (url.pathname === '/rooms' && request.method === 'GET') {
      const listed = await callObject(registry, () => new Request('https://registry/public'));
      return new Response(await listed.text(), {
        headers: { 'content-type': 'application/json', 'cache-control': 'no-store' },
      });
    }

    // --- the round archive ------------------------------------------------------------------
    //
    // What a person writing in actually gives you is a time. "Somebody used a King and nobody
    // took a penalty, Tuesday evening" — no room code, no logs, no report filed. So the archive
    // is asked by hour and answers with a listing, and one of those keys fetches the document
    // `POST /replay` runs through the real engine.
    //
    // Behind `RECORDINGS_KEY`, which is deliberately its own secret rather than the debug key:
    // a recording is every hand at one table, and `ROOM_DEBUG_KEY` opens `RoomState` on nothing
    // but a room code, which is why wrangler.jsonc says it must stay absent from a deployment.
    // This one grants exactly one thing.
    //
    // A 404 for a missing or wrong key, and the same 404 when no bucket is bound — the rule the
    // rest of this service follows: a door that says "you need a key" has told a stranger there
    // is something here worth having one for.
    if (url.pathname === '/rounds') {
      const key = env.RECORDINGS_KEY;
      if (!key || !env.ARCHIVE || !keyMatches(request.headers.get('x-recordings-key'), key)) {
        return new Response('not found', { status: 404 });
      }

      // One object, by the key a listing gave.
      const wanted = url.searchParams.get('at');
      if (wanted) {
        const stored = await env.ARCHIVE.get(wanted);
        if (!stored) return new Response('no such round', { status: 404 });
        return new Response(stored.body, { headers: { 'content-type': 'application/json' } });
      }

      // Or by the deal, which is the half a crash report can give you.
      //
      // A report names `gameId`, the round and the turn, and deliberately never the room code:
      // a code is a join credential and `scrubReport` exists to strip it. So the deal has to be
      // enough on its own, and a pointer written beside each round makes it one lookup rather
      // than a scan of every hour anybody might have meant.
      //
      // **This is why there is no gameId index in the registry**, which was the other way to do
      // it. A registry row is leased and forgotten when its room dies, so an index there would
      // expire at exactly the moment it started being needed — a letter arrives days later, and
      // by then the room is long gone and its code resolves to nothing. The archive outlives
      // the room by thirty days, so the pointer belongs beside the thing it points at.
      const deal = url.searchParams.get('game');
      if (deal) {
        if (!/^[A-Za-z0-9_-]{1,64}$/.test(deal)) {
          return new Response('that is not a deal id', { status: 400 });
        }
        const listed = await env.ARCHIVE.list({
          prefix: `by-game/${deal}/`,
          limit: ARCHIVE_PAGE,
          include: ['customMetadata'],
        });
        return Response.json({
          rounds: listed.objects.map((one) => ({ at: one.customMetadata?.at, ...one.customMetadata })),
          more: listed.truncated,
        });
      }

      // Or the hour, as a prefix: `2026/09/08` is a day, `2026/09/08/22` an evening hour.
      // Narrower than a whole day is the point — a listing is a page of a thousand at most,
      // and an evening of rooms is far short of that.
      const from = url.searchParams.get('from') ?? '';
      if (!/^[0-9/]{0,13}$/.test(from)) {
        return new Response('from must look like 2026/09/08/22', { status: 400 });
      }
      // `include` is not optional politeness: without it R2 answers with keys and sizes and
      // drops every custom field, so a listing came back with nothing in it to tell one game
      // from another — which is the whole job of a listing here.
      const listed = await env.ARCHIVE.list({
        prefix: from,
        limit: ARCHIVE_PAGE,
        include: ['customMetadata'],
      });
      return Response.json({
        rounds: listed.objects
          // The by-deal pointers live in the same bucket so one lifecycle rule expires both.
          // They are an index rather than a round, and have no business in a listing of hours.
          .filter((one) => !one.key.startsWith('by-game/'))
          .map((one) => ({
            at: one.key,
            uploaded: one.uploaded,
            size: one.size,
            ...one.customMetadata,
          })),
        more: listed.truncated,
      });
    }

    // --- reaching a room ------------------------------------------------------------------
    //
    // The code is resolved through the registry FIRST, and `idFromName` is reached only for a
    // code it has issued. This is the whole of design R4: not a check that a room is
    // legitimate, but the fact that an unknown code never touches a Durable Object at all,
    // and therefore never creates or bills one.
    const code = url.searchParams.get('room');
    if (!code) {
      return new Response('missing room code', { status: 400 });
    }

    // The shape first, here, where there is no state to wake. Every live code is in one
    // Durable Object, so `resolve` is a round trip to the only single-threaded thing in the
    // path — and a scan does not have to send plausible codes to cost the registry one each.
    // A string that could never have been issued is answered by the stateless half.
    //
    // The answer is the same 404 an unknown code gets, so this does not become an oracle
    // that sorts guesses into "wrong shape" and "right shape, wrong room".
    if (!looksLikeRoomCode(code)) {
      return new Response('no such room', { status: 404 });
    }

    // Attributed, so the registry can count this source's wrong guesses. A private room is
    // reachable by its code and by nothing else, and 31^6 is worth scanning if nothing counts
    // the misses — which, until now, nothing did.
    //
    // Retried on a transient failure (durable.mjs): at worst one wrong guess is counted twice.
    const source = await sourceIdOf(request);
    const resolved = await (
      await callObject(
        registry,
        () =>
          new Request(
            `https://registry/resolve?code=${encodeURIComponent(code)}` +
              `&source=${encodeURIComponent(source)}`,
          ),
      )
    ).json();

    if (resolved.throttled) {
      // Deliberately a different status from the 404 a miss gets. It says "you have guessed
      // too often", which the guesser already knows, and never says whether the code they
      // just tried exists — so it is not an oracle.
      return new Response('too many attempts', { status: 429 });
    }

    if (!resolved.known) {
      return new Response('no such room', { status: 404 });
    }

    // One Durable Object per room — the unit of isolation (design D9). The Worker does
    // nothing but route, because its ~10 ms CPU budget allows nothing more; the engine work
    // happens inside the object, which is where the real CPU budget is.
    //
    // Joining is a GET (the socket's upgrade) with no body, so a transient failure is retried
    // (durable.mjs); anything else goes once.
    const id = env.ROOM.idFromName(resolved.room.roomId);
    if (request.method === 'GET') return callObject(() => env.ROOM.get(id), () => request);
    return env.ROOM.get(id).fetch(request);
}
