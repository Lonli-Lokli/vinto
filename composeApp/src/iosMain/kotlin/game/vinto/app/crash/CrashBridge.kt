package game.vinto.app.crash

import game.vinto.app.BUILD_COMMIT
import game.vinto.app.BUILD_NUMBER
import game.vinto.app.SENTRY_DSN
import game.vinto.app.appVersion
import game.vinto.app.isEmulatedDevice
import kotlin.concurrent.Volatile
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.getStackTraceAddresses

/**
 * The door between Kotlin and `sentry-cocoa`, which Kotlin/Native cannot see (design D3, D4).
 *
 * Swift reads the build from here when it starts the SDK (`PhoneReports.swift`), and registers the
 * closure every Kotlin report leaves by (`KotlinReports.swift`). One object, so the names Swift
 * calls are the ones written here rather than a file facade's, which an `.ios.kt` file would
 * otherwise mangle.
 */
object CrashBridge {
    /** The DSN every build carries, as the hand-built reporter used it. */
    val dsn: String get() = SENTRY_DSN

    /** `vinto@<version>`, the release the web and Android name too. */
    val releaseName: String get() = "vinto@${appVersion()}"

    /** The build number, Sentry's `dist`. */
    val dist: String get() = BUILD_NUMBER

    /** The commit the build was made from, sent as the `commit` tag. */
    val commit: String get() = BUILD_COMMIT

    /** Which bucket a report lands in: a release build's or a debug build's. */
    val environment: String get() = sentryEnvironment()

    /**
     * The simulator, which starts nothing: the one question both phones ask ([isEmulatedDevice]),
     * so Swift's start and [Crashes.install] cannot disagree.
     */
    val emulated: Boolean get() = isEmulatedDevice

    /** Null until Swift registers, which it does only where the SDK started. */
    @Volatile
    internal var sink: ((BridgedReport) -> Unit)? = null

    /** The rule about what may leave ([scrubReport]), for Swift's `beforeSend`. */
    fun scrub(text: String): String = scrubReport(text)

    /**
     * Swift's closure, registered when the SDK has started and before [Crashes.install] runs: the
     * SwiftUI app's `init` comes before its first view, which is where the install is.
     */
    fun register(report: (BridgedReport) -> Unit) {
        sink = report
    }
}

/**
 * One report, as Swift is handed it: plain values, nothing of Sentry's (design D4).
 *
 * [chain] is the throwable first and then each cause, the order Kotlin holds them in; Swift turns
 * it round, since Sentry wants the oldest cause first.
 */
class BridgedReport(
    /** Fatal from the unhandled-exception hook, not fatal from [Crashes.report]. */
    val fatal: Boolean,
    /** [CrashSurface]'s name, the `surface` tag. */
    val surface: String,
    /** The deal's address ([CrashPlace]), the `deal` context; null where the app knows none. */
    val gameId: String?,
    val round: Int?,
    val turn: Int?,
    val chain: List<BridgedThrowable>,
)

/** A throwable or one of its causes: the qualified type, the scrubbed message and the frames. */
class BridgedThrowable(
    val type: String,
    val message: String,
    /** Newest first, starting at the `throw` site. */
    val frames: List<BridgedFrame>,
)

/**
 * A raw return address, as Kotlin stored it and as `sentry-cocoa` sends its own: nobody on the
 * device adjusts it, the symbolicator does (design D4, "Addresses"). [ours] is the in-app flag,
 * `CrashFrame.isOurs()`'s `game.vinto.` rule.
 */
class BridgedFrame(val address: Long, val ours: Boolean)

/** What Swift is handed for [error]: its chain of causes, each with its frames. */
internal fun bridgedReport(
    error: Throwable,
    fatal: Boolean,
    surface: CrashSurface,
    place: CrashPlace,
): BridgedReport = BridgedReport(
    fatal = fatal,
    surface = surface.name,
    gameId = place.gameId,
    round = place.round,
    turn = place.turn,
    chain = causeChain(error).map(::bridgedThrowable),
)

/** [error] and each cause below it, once each: a cause that points back up ends the chain. */
internal fun causeChain(error: Throwable): List<Throwable> {
    val chain = mutableListOf<Throwable>()
    var next: Throwable? = error
    while (next != null && chain.none { it === next }) {
        chain += next
        next = next.cause
    }
    return chain
}

@OptIn(ExperimentalNativeApi::class)
private fun bridgedThrowable(error: Throwable): BridgedThrowable {
    val type = error::class.qualifiedName
    val frames = namedFrames(error.getStackTraceAddresses(), error.getStackTrace().asList())
    return BridgedThrowable(
        type = type ?: "kotlin.Throwable",
        message = scrubReport(error.message.orEmpty()),
        frames = throwSite(type, frames).map { BridgedFrame(it.address, it.ours) },
    )
}

/** A stored address and the functions its printed lines name: several where frames were inlined. */
internal class NamedFrame(val address: Long, val functions: List<String>) {
    val ours: Boolean get() = functions.any { OUR_PACKAGE in it }
}

/**
 * Pairs each stored address with the `getStackTrace()` lines printed for it.
 *
 * A line prints the address minus one, for Kotlin's own symbolizer (design D4); one equal to the
 * address is taken too. A frame no line matches names nothing, so it is never mistaken for a
 * constructor.
 */
internal fun namedFrames(addresses: List<Long>, lines: List<String>): List<NamedFrame> {
    val printed = lines.mapNotNull { line ->
        printedFrame.find(line)?.let { match ->
            match.groupValues[1].toULongOrNull(HEX)?.toLong()?.let { it to match.groupValues[2] }
        }
    }
    return addresses.map { address ->
        NamedFrame(
            address = address,
            functions = printed
                .filter { (at, _) -> at == address - 1 || at == address }
                .map { (_, function) -> function },
        )
    }
}

/**
 * The frames from the `throw` site down, without the constructors that captured them.
 *
 * `Throwable` captures its stack in its constructor, so the first frames are
 * `kotlin.Throwable#<init>` and each subclass's, and Sentry names an issue after the top in-app
 * frame. Dropped by what each frame's lines name, never by count: the leading constructors up to
 * and including [type]'s own, or, where [type]'s is not among them, the standard library's alone.
 * A frame whose lines were not matched ends the run, so it drops nothing below it.
 */
internal fun throwSite(type: String?, frames: List<NamedFrame>): List<NamedFrame> {
    val constructors = frames.takeWhile { frame ->
        frame.functions.isNotEmpty() && frame.functions.all { CONSTRUCTOR in it }
    }
    val own = type?.let { name ->
        constructors.indexOfLast { frame -> frame.functions.any { "kfun:$name$CONSTRUCTOR" in it } }
    } ?: -1
    val dropped = if (own >= 0) {
        own + 1
    } else {
        constructors.takeWhile { frame -> frame.functions.all { STDLIB in it } }.size
    }
    return frames.drop(dropped)
}

/** A `getStackTrace()` line's address and what follows it, the function. */
private val printedFrame = Regex("""\b0x([0-9a-fA-F]+)\s+(.*)$""")

private const val HEX = 16
private const val CONSTRUCTOR = "#<init>"
private const val STDLIB = "kfun:kotlin."
private const val OUR_PACKAGE = "game.vinto."
