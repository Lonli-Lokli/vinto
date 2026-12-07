package game.vinto.app.crash

/**
 * Crash reporting for the clients: what a report is allowed to contain, and how it is sent.
 *
 * The room's half of this is `worker/cloudflare/sentry.mjs`, and this is deliberately its
 * mirror rather than its cousin — the same DSN parsing, the same scrubbing rules, the same
 * envelope. Two implementations because the two runtimes share no code, one set of rules
 * because a room code leaking from a phone is exactly as bad as one leaking from the edge.
 *
 * Everything here is pure and target-independent, so it is tested on the JVM and true wherever the
 * app sends its own envelope: the web and the desktop, and iOS until it has the SDK. The only
 * platform-specific part is *when* a crash is noticed, which is [CrashPipe.ByHand]. Android
 * reports through the Sentry SDK instead, under the same rules (`PhoneReports.kt`).
 */

/** A DSN split into the two things a POST needs. */
data class Dsn(val key: String, val url: String)

/**
 * Reads a DSN, or answers null.
 *
 * A DSN looks like `https://<key>@<host>/<projectId>`. The key is **write-only** — it can
 * submit events and cannot read them — which is the only reason it may sit inside an app
 * anybody can unzip. Null for anything unparseable, so a typo switches reporting off rather
 * than throwing on the path that was already going wrong.
 */
fun parseDsn(dsn: String?): Dsn? {
    if (dsn.isNullOrBlank()) return null

    val scheme = dsn.substringBefore("://", missingDelimiterValue = "")
    val rest = dsn.substringAfter("://", missingDelimiterValue = "")
    if (scheme.isEmpty() || rest.isEmpty()) return null

    val key = rest.substringBefore('@', missingDelimiterValue = "")
    val hostAndPath = rest.substringAfter('@', missingDelimiterValue = "")
    if (key.isEmpty() || hostAndPath.isEmpty()) return null

    val host = hostAndPath.substringBefore('/', missingDelimiterValue = "")
    val projectId = hostAndPath.substringAfter('/', missingDelimiterValue = "")
    if (host.isEmpty() || projectId.isEmpty()) return null

    return Dsn(key = key, url = "$scheme://$host/api/$projectId/envelope/")
}

private val roomInUrl = Regex("""([?&]room=)[A-Za-z0-9]+""", RegexOption.IGNORE_CASE)

// The `\\?` before every quote is not decoration. Scrubbing runs over the *serialised*
// event, so by the time these patterns see a room code the JSON escaping has already turned
// `room: "7KQ2MP"` into `room: \"7KQ2MP\"` — and a pattern that expects a bare quote then
// matches nothing and reports clean. That is the worst possible failure for a scrubber: it
// is silent, and it only happens for the values that came from a stack trace, which is
// exactly where a secret ends up.
private val roomInText = Regex("""\b(room|code)\s*[:=]\s*\\?"?[A-Z0-9]{6}""", RegexOption.IGNORE_CASE)
private val tokenish = Regex(
    """(\\?["']?token\\?["']?\s*[:=]\s*\\?"?)[A-Za-z0-9_-]{8,}""",
    RegexOption.IGNORE_CASE,
)
private val ipv4 = Regex("""\b\d{1,3}\.\d{1,3}\.\d{1,3}\.\d{1,3}\b""")

/**
 * Removes anything that could identify a player or hand over a seat.
 *
 * Applied to the whole serialised report rather than to named fields, because the field that
 * leaks is always the one nobody thought to name. A room code is the specific hazard: it is a
 * shared secret that travels in a URL, so an unscrubbed message publishes one into a store
 * that people read.
 */
fun scrubReport(text: String): String = text
    .replace(roomInUrl) { "${it.groupValues[1]}<redacted>" }
    .replace(roomInText) { "${it.groupValues[1]}=<redacted>" }
    .replace(tokenish) { "${it.groupValues[1]}<redacted>" }
    .replace(ipv4, "<redacted>")

/** Where a crash happened, coarsely. Never which room, never which player. */
enum class CrashSurface { SOLO, ONLINE, LESSON, MENU }

/**
 * Where in a game the app was, for a crash report.
 *
 * The mirror of the room's `roomContext` in `sentry.mjs`, and for the same reason: without it
 * a report says only that *a* client on *a* surface failed, which is a sentence rather than
 * an address. With it a report names the deal — the same `gameId` the bug-report control puts
 * in an exported recording — and roughly where in the game it was.
 *
 * Three fields and no fourth. **No room code**: a code is a join credential, [scrubReport]
 * would strip one that arrived through a stack trace, and this is the same rule applied on
 * purpose before anything is built. **No nickname, no seat, no device**: a seat is not a
 * person and this is the pipe that quietly grows a user record if nobody says otherwise.
 *
 * `turn` rather than an action index because it is what the *view* carries, and the view is
 * the one thing a local game and an online one hold identically — a crash address that only
 * worked in solo play would be missing from exactly the sessions that are hardest to
 * reproduce.
 */
data class CrashPlace(
    val gameId: String? = null,
    val round: Int? = null,
    val turn: Int? = null,
) {
    val isEmpty: Boolean get() = gameId == null && round == null && turn == null
}

/**
 * The one envelope Sentry's ingest endpoint takes: three lines of JSON.
 *
 * Built by hand for the reason `sentry.mjs` gives and one more: the wasm client is the target
 * with no size headroom left, and this is the whole of what an SDK would do for a Kotlin
 * exception. See `design.md` §A9 for the measurement that settled it — for the web; on a phone
 * the SDK catches what no Kotlin `try` sees, and `report-through-the-sentry-sdk` moved them to it.
 *
 * There is **no `user` object and no device id**, ever. Vinto has no accounts, a seat is not
 * a person, and a crash report is the pipe that quietly grows one if nobody says otherwise.
 */

/**
 * The platform identifiers Sentry actually knows, as a type rather than a string.
 *
 * Sentry's `platform` is a fixed vocabulary and it is not decoration: it is what selects the
 * processing an event gets, and applying an R8 mapping or a dSYM is part of that processing.
 * Anything outside the vocabulary is filed as `other`, which is accepted, indexed, and never
 * symbolicated — so a wrong value here is invisible until somebody opens a report and finds
 * `ol0.d` where a stack should be. Which is how it was found.
 *
 * An enum because the old field was a `String` holding `platformName()`, a sentence written for
 * a person to read. A new target now has to pick one of these to compile.
 */
enum class SentryPlatform(val id: String) {
    /** Android and the desktop JVM. The word that gets an R8 mapping applied. */
    JAVA("java"),

    /** Kotlin/Native on Apple: the platform a dSYM is read under. */
    COCOA("cocoa"),

    /** The browser, Wasm included — the frames arrive through the same JS error shapes. */
    JAVASCRIPT("javascript"),
}

data class CrashReport(
    val eventId: String,
    val sentAtIso: String,
    val timestampSeconds: Double,
    val platform: SentryPlatform,
    val release: String,
    /**
     * Which build of [release] this is — the commit count, the same number the stores take.
     *
     * The marketing version is `1.0` and will be for a long time, so without this every report
     * ever filed belongs to one release and no report can be told from one three weeks older.
     */
    val dist: String,
    /**
     * The commit this build came from, short.
     *
     * Beside [dist] rather than instead of it: the build number is what a player can read off
     * the home screen and what the stores index, and this is what a repository can be opened at.
     * A count only names a revision while the build came off master with a clean tree.
     */
    val commit: String,
    /** The machine in words — "Android 34", "iOS 26.5" — for a person, as a tag. */
    val os: String,
    val environment: String,
    val surface: CrashSurface,
    val type: String,
    val message: String,
    val frames: List<String> = emptyList(),
    /**
     * What caused this, and what was suppressed under it, oldest first — the order Sentry reads a
     * chain in, with the failure this report is about after them.
     */
    val chained: List<ChainedException> = emptyList(),
    /** The modules whose frames Sentry can look up in an uploaded debug file — see [WasmImage]. */
    val images: List<WasmImage> = emptyList(),
    val place: CrashPlace = CrashPlace(),
)

/**
 * The web build's WebAssembly, as Sentry files its debug file: by the module's `build_id`.
 *
 * Without it a wasm frame is a function name and nothing else. With it — in the event's
 * `debug_meta`, and a frame marked as an offset into it — Sentry reads the debug file
 * `tools/wasm-symbols.mjs` wrote and uploaded, and the frame names its Kotlin file and line.
 *
 * The debug id is the `build_id`'s 16 bytes as a UUID with a zero age, which is how Sentry's own
 * reader (`symbolic`) derives it and what `@sentry/wasm` sends.
 */
data class WasmImage(val codeFile: String, val buildId: String) {
    val debugId: String get() = buildId.padEnd(BUILD_ID_HEX, '0').take(BUILD_ID_HEX) + "0"

    /** The module's file name, which is what a frame's URL is matched on — never its host. */
    internal val fileName: String get() = codeFile.substringAfterLast('/')
}

/**
 * Reads the tag the deploy writes into `index.html`: `<file>.wasm <32 hex digits>`.
 *
 * Null for anything else, so a hand-edited page or a development server reports as it always did
 * rather than pointing Sentry at a debug file that does not exist.
 */
internal fun wasmImageFrom(tag: String, resolve: (file: String) -> String): WasmImage? {
    val parts = tag.trim().split(' ')
    if (parts.size != 2) return null
    val (file, buildId) = parts
    if (!file.endsWith(".wasm") || !buildIdShape.matches(buildId)) return null
    return WasmImage(codeFile = resolve(file), buildId = buildId)
}

private const val BUILD_ID_HEX = 32
private val buildIdShape = Regex("[0-9a-f]{$BUILD_ID_HEX}")

fun crashEnvelope(report: CrashReport): String = with(report) {
    val body = buildString {
        append("""{"event_id":"""").append(eventId).append("""","timestamp":""").append(timestampSeconds)
        append(""","platform":"""").append(platform.id).append('"')
        append(""","level":"error","logger":"vinto-app"""")
        append(""","release":"""").append(release).append('"')
        append(""","dist":"""").append(dist).append('"')
        append(""","environment":"""").append(environment).append('"')
        append(""","tags":{"surface":"""").append(surface.name)
        append("""","os":""").append(json(os))
        append(""","commit":""").append(json(commit)).append('}')
        // Omitted entirely when there is nothing to say, rather than sent as three nulls: an
        // `extra` block that is always present teaches a reader to skim past it.
        if (!place.isEmpty) {
            append(""","extra":{""")
            val parts = buildList {
                place.gameId?.let { add(""""gameId":""" + json(it)) }
                place.round?.let { add(""""round":$it""") }
                place.turn?.let { add(""""turn":$it""") }
            }
            append(parts.joinToString(","))
            append('}')
        }
        append(""","exception":{"values":[""")
        chained.forEach { appendException(it.type, it.message, it.frames, images).append(',') }
        appendException(type, message, frames, images)
        append("""]}""")
        // Inside the event's own braces. It was once written after the one closing the event, as
        // an R8 mapping's id, and Sentry dropped it without a word (`CrashFramesTest`).
        if (images.isNotEmpty()) {
            append(""","debug_meta":{"images":[""")
            images.forEachIndexed { index, image ->
                if (index > 0) append(',')
                append("""{"type":"wasm","code_file":""").append(json(image.codeFile))
                append(""","code_id":""").append(json(image.buildId))
                append(""","debug_id":""").append(json(image.debugId)).append('}')
            }
            append("""]}""")
        }
        append('}')
    }

    val header = """{"event_id":"$eventId","sent_at":"$sentAtIso"}"""
    header + "\n" + """{"type":"event"}""" + "\n" + scrubReport(body)
}

/** One entry of `exception.values`. */
private fun StringBuilder.appendException(
    type: String,
    message: String,
    frames: List<String>,
    images: List<WasmImage>,
): StringBuilder {
    append("""{"type":""").append(json(type))
    append(""","value":""").append(json(message))
    if (frames.isNotEmpty()) {
        append(""","stacktrace":{"frames":[""")
        // Sentry wants the newest frame last; a Kotlin stack trace is newest first.
        frames.asReversed().forEachIndexed { index, frame ->
            if (index > 0) append(',')
            appendFrame(parseFrame(frame), images)
        }
        append("""]}""")
    }
    return append('}')
}

/**
 * One frame, in the fields Sentry reads for the shape it turned out to be.
 *
 * `in_app` is set on every frame rather than only on ours, because Sentry treats an ABSENT
 * `in_app` as unknown and a `false` as "library" — and it is the false ones that let it fold
 * Kotlin's and Compose's internals away and name the issue after our own topmost frame. The first
 * real report was titled after `kotlin.Throwable#<init>`, which is where every crash begins and
 * therefore tells nobody anything.
 *
 * A native frame carries `instruction_addr` and `package`. That is half of what a dSYM lookup
 * needs: the other half is the image the address falls in, named in `debug_meta` with its UUID and
 * load address, and this envelope does not send one for iOS — moving iOS onto `sentry-cocoa`
 * (`report-through-the-sentry-sdk` §3) is what brings it. A JVM frame carries the file and line,
 * which is all Sentry needs when the build is not minified — and, once R8 is on, what a mapping
 * file is applied to.
 */
private fun StringBuilder.appendFrame(frame: CrashFrame, images: List<WasmImage>) {
    append('{')
    when (frame) {
        // **Split at the last dot**, because that is how Sentry keys a mapping: `module` is the
        // class and `function` is the method, and an R8 mapping rewrites both. The whole name
        // used to go out as `function` with no `module`, so there was nothing for an uploaded
        // mapping to match and a release stack stayed `ol0.d` however well the upload had gone.
        is CrashFrame.Jvm -> {
            val module = frame.function.substringBeforeLast('.', missingDelimiterValue = "")
            if (module.isNotEmpty()) append(""""module":""").append(json(module)).append(',')
            append(FUNCTION_KEY).append(json(frame.function.substringAfterLast('.')))
            append(""","filename":""").append(json(frame.file))
            frame.line?.let { append(""","lineno":""").append(it) }
        }

        is CrashFrame.Native -> {
            append(FUNCTION_KEY).append(json(frame.function))
            append(""","package":""").append(json(frame.image))
            append(""","instruction_addr":""").append(json(frame.address))
        }

        // The name comes from the module's own name section, so the frame reads
        // `game.vinto.app.main` whatever else happens. The address is what makes it a line: a
        // frame in a module named in `debug_meta` is marked native, at that offset into it, and
        // Sentry looks it up in the debug file (`WasmImage`). Skia's module has none, and no
        // names either: its frames say the module, the function's index and the offset.
        is CrashFrame.Wasm -> {
            append(FUNCTION_KEY).append(json(frame.function))
            append(""","package":""").append(json(frame.module))
            append(""","instruction_addr":""").append(json(frame.address))
            val image = images.indexOfFirst { it.fileName == frame.module }
            if (image >= 0) append(""","platform":"native","addr_mode":"rel:""").append(image).append('"')
        }

        // Line AND column, because that is the pair a JavaScript source map is keyed on.
        is CrashFrame.Script -> {
            frame.function?.let { append(FUNCTION_KEY).append(json(it)).append(',') }
            append(""""filename":""").append(json(frame.file))
            frame.line?.let { append(""","lineno":""").append(it) }
            frame.column?.let { append(""","colno":""").append(it) }
        }

        // Nothing was understood, so the whole line goes where it always went. Sentry shows it
        // verbatim, which is worse than a parsed frame and much better than a dropped one.
        is CrashFrame.Unparsed -> append(""""filename":""").append(json(frame.raw))
    }
    append(""","in_app":""").append(frame.isOurs())
    append('}')
}

/** The auth header Sentry's ingest wants. The key is write-only; see [parseDsn]. */
fun sentryAuth(key: String): String =
    "Sentry sentry_version=7, sentry_key=$key, sentry_client=vinto-app/1"

/** Written by every frame shape that has a name to give, which is all of them but a bare URL. */
private const val FUNCTION_KEY = """"function":"""

/** The shortest Unicode escape JSON accepts, so a control character is padded to it. */
private const val UNICODE_ESCAPE_DIGITS = 4
private const val HEX = 16

/** Minimal JSON string escaping — the values here are messages and file names. */
private fun json(value: String): String = buildString {
    append('"')
    for (character in value) {
        when {
            character == '"' -> append("\\\"")
            character == '\\' -> append("\\\\")
            character == '\n' -> append("\\n")
            character == '\r' -> append("\\r")
            character == '\t' -> append("\\t")
            character < ' ' -> {
                append("\\u")
                append(character.code.toString(HEX).padStart(UNICODE_ESCAPE_DIGITS, '0'))
            }
            else -> append(character)
        }
    }
    append('"')
}
