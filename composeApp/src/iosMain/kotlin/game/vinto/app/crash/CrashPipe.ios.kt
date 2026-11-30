package game.vinto.app.crash

import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.setUnhandledExceptionHook

/**
 * iOS reports through `sentry-cocoa`, by way of the Swift bridge (design D3, D4).
 *
 * The SDK catches what no Kotlin `try` sees, a signal or a Swift trap, and keeps its own store, so
 * the envelope this file used to build, store and wait on is gone (task 3.6). What Kotlin adds is
 * what only Kotlin knows: the frames at its own addresses and where in a game the app was.
 */
internal actual val crashPipe: CrashPipe = CrashPipe.Sdk(::startBridge)

/**
 * Answers how a failure the app survives reaches the SDK, and hooks the one that ends it.
 *
 * Swift started the SDK already (`iOSApp.init`); null when it did not, which is when it registered
 * nothing, or when there is no DSN worth the name. The hook is Kotlin/Native's own: Swift hands the
 * report to the SDK's crash handler and returns, and the runtime then terminates as it always did.
 */
@OptIn(ExperimentalNativeApi::class)
internal fun startBridge(
    dsn: String,
    surface: () -> CrashSurface,
    place: () -> CrashPlace,
): ((Throwable) -> Unit)? {
    if (parseDsn(dsn) == null) return null
    val sink = CrashBridge.sink ?: return null

    setUnhandledExceptionHook { error ->
        // Never in the way of the termination: a report that fails must not stop the crash.
        runCatching { sink(bridgedReport(error, fatal = true, surface(), place())) }
    }

    // The same handful per process as Android, each failure once: a socket loop that throws every
    // second must not spend the project's quota.
    val budget = ReportBudget()
    return { error ->
        if (budget.admits(error)) sink(bridgedReport(error, fatal = false, surface(), place()))
    }
}
