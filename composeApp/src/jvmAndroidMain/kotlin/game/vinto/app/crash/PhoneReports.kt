package game.vinto.app.crash

import io.sentry.EventProcessor
import io.sentry.Hint
import io.sentry.SentryBaseEvent
import io.sentry.SentryEvent
import io.sentry.SentryOptions
import io.sentry.hints.Backfillable
import io.sentry.hints.Cached
import io.sentry.protocol.SentryTransaction
import io.sentry.util.HintUtils

/**
 * What a phone hands the Sentry SDK, and what it takes back out before anything leaves.
 *
 * Written against the SDK's JVM core, in the source set Android shares with the JVM, so the JVM
 * suites can hold every decision here (`PhoneReportsTest`). Android's own switches — the
 * screenshot, the view hierarchy, app start and frames, which exist only on `SentryAndroidOptions` —
 * are `vintoAndroidOptions` (`PhoneReports.android.kt`, held by its host test). The web and the
 * desktop do not come through here: they keep the hand-built envelope in `Crash.kt` (design D1).
 */

/**
 * The SDK's options, from the build and nothing ambient, so one test reads every decision.
 *
 * [surface] and [place] are read when an event is made, not when this runs, as `Where` always was: a
 * report wants the screen that was showing, not the one showing when reporting started.
 */
internal fun vintoSentryOptions(
    options: SentryOptions,
    build: SdkBuild,
    surface: () -> CrashSurface,
    place: () -> CrashPlace,
) {
    options.dsn = build.dsn
    // The names the hand-built reporter sent, so the issue history and gulnya's read-back gate
    // (`sentry-readable.mjs`) carry on across the change rather than starting again.
    options.release = "vinto@${build.version}"
    options.dist = build.buildNumber
    options.environment = build.environment
    options.setTag(COMMIT_TAG, build.commit)

    // Nothing personal of the SDK's own accord: no `{{auto}}` IP address, no machine name.
    options.isSendDefaultPii = false
    options.isAttachServerName = false

    // App starts and screen loads traced, at the portfolio's one rate (AC-2 of the task
    // gulnya/perf-regression-and-field-metrics): Android's app-start and slow and frozen frame
    // switches ride on these traces (`vintoAndroidOptions`). Every transaction is scrubbed as an
    // event is, below.
    options.tracesSampleRate = TRACES_SAMPLE_RATE
    // No profiling and no replay. Neither is something this app does (the plan's profile quota is
    // 0), and a replay records the screen. The defaults say the same today; said here so a new
    // default cannot.
    options.profilesSampleRate = null
    options.profileSessionSampleRate = null
    options.sessionReplay.sessionSampleRate = null
    options.sessionReplay.onErrorSampleRate = null

    // No sessions. `sentry-android` gives each one the per-install id as `did`, and a session
    // never passes through `beforeSend` (design D5). What that costs is release health, which
    // Vinto never had.
    options.isEnableAutoSessionTracking = false

    // The SDK's handler in place of the app's own: it reports, then chains to the platform's, as
    // `installCrashHandler` did.
    options.isEnableUncaughtExceptionHandler = true

    // Our frames, as `CrashFrame.isOurs()` reads them, so an issue is named after Vinto's code and
    // not Compose's. The SDK's own guess is the application id, `app.kupalinka.vinto`, which is
    // not the package any of the code is in.
    options.addInAppInclude(OUR_PACKAGE)

    options.addEventProcessor(Address(surface, place))
    options.beforeSend = SentryOptions.BeforeSendCallback { event, _ -> scrubEvent(event) }
    // A transaction carries the same per-install ids as an event (`DefaultAndroidEventProcessor`
    // merges the user into both) and never passes through `beforeSend`.
    options.beforeSendTransaction =
        SentryOptions.BeforeSendTransactionCallback { transaction, _ -> scrubTransaction(transaction) }
}

/**
 * The share of app starts and screen loads traced, Sentry's `tracesSampleRate`: every one, as in
 * every game of the portfolio (games-core's `CrashReports.TRACES_SAMPLE_RATE`).
 *
 * The quota arithmetic (gulnya's kirunak/tasks/perf-regression-and-field-metrics/notes.md, "Sample
 * rates"): one Sentry org with 5,000,000 spans a month; a launch makes at most two transactions
 * (an app start and a screen load) of at most 50 spans, so 100 spans a launch. Every game's
 * sessions together came to 0.40M spans at this rate, 8%; the rate is lowered, to 20,000 over the
 * sessions, once the games pass about 20,000 a month. Vinto keeps no sessions, so its launches
 * are counted by these transactions themselves.
 */
internal const val TRACES_SAMPLE_RATE = 1.0

/** What a build tells the Sentry SDK about itself. */
internal data class SdkBuild(
    val dsn: String,
    /** The marketing version, `1.1`. Sentry's `release` is `vinto@` and this. */
    val version: String,
    /** The build number, which is Sentry's `dist`: two builds of `1.1` are two builds. */
    val buildNumber: String,
    /** The commit, short, so a report opens against its own code. */
    val commit: String,
    val environment: String,
)

/**
 * The surface and the deal, stamped onto an event this process made.
 *
 * Not onto one from an earlier run — an ANR or a native crash that the SDK finds on the next launch
 * and sends then — because the app is somewhere else by that time, and an address that is
 * confidently wrong is worse than none. Those arrive with no surface and no deal, and so does the
 * event that says why the last run ended, which this process makes about the one before it.
 */
private class Address(
    private val surface: () -> CrashSurface,
    private val place: () -> CrashPlace,
) : EventProcessor {

    override fun process(event: SentryEvent, hint: Hint): SentryEvent {
        if (fromAnEarlierRun(hint) || isAboutTheLastRun(event)) return event

        event.setTag(SURFACE_TAG, surface().name)
        // Omitted rather than sent empty, as the hand-built `extra` was: a block that is always
        // there teaches a reader to skim past it.
        val deal = place()
        if (!deal.isEmpty) {
            event.contexts.put(
                DEAL_CONTEXT,
                buildMap<String, Any> {
                    deal.gameId?.let { put("gameId", it) }
                    deal.round?.let { put("round", it) }
                    deal.turn?.let { put("turn", it) }
                },
            )
        }
        return event
    }

    private fun fromAnEarlierRun(hint: Hint): Boolean =
        HintUtils.hasType(hint, Backfillable::class.java) || HintUtils.hasType(hint, Cached::class.java)

    /** Why the last run ended (`ExitReasons.android.kt`): made now, about a run that is over. */
    private fun isAboutTheLastRun(event: SentryEvent): Boolean = event.getTag(EXIT_SOURCE_TAG) == EXIT_SOURCE
}

/**
 * Takes out everything that names a person, a phone or a room, the SDK's own additions first.
 *
 * `sentry-android` 8.55.0 puts the per-install id it keeps in a file of its own on every event twice,
 * as `user.id` and as `device.id` (`DefaultAndroidEventProcessor.mergeUser`,
 * `DeviceInfoUtil.getDeviceId`), and adds the phone's boot time, which is the same instant on every
 * report from one phone until it restarts and so ties them together as surely as an id. The name
 * and the server name are not set by this version, and are cleared so that a later one cannot.
 *
 * Then the words: every message, exception and breadcrumb runs through [scrubReport], the rule the
 * hand-built envelope applies, so a room code that reached a message is redacted on a phone exactly
 * as it is on the web. What is left — the model, the OS, the stack — is what a crash is read against
 * and identifies nobody.
 */
internal fun scrubEvent(event: SentryEvent): SentryEvent {
    scrubWhatEveryReportCarries(event)
    event.message?.let { message ->
        message.message = message.message?.let(::scrubReport)
        message.formatted = message.formatted?.let(::scrubReport)
    }
    event.exceptions?.forEach { exception -> exception.value = exception.value?.let(::scrubReport) }
    return event
}

/**
 * A trace, scrubbed as an event is: the same ids, name, boot time and breadcrumbs. What is left is
 * the activity's name, the start's spans and the frame counts, which identify nobody.
 */
internal fun scrubTransaction(transaction: SentryTransaction): SentryTransaction {
    scrubWhatEveryReportCarries(transaction)
    return transaction
}

private fun scrubWhatEveryReportCarries(report: SentryBaseEvent) {
    report.user = null
    report.serverName = null
    report.contexts.device?.let { device ->
        device.id = null
        device.name = null
        device.bootTime = null
    }
    report.breadcrumbs?.forEach { crumb ->
        crumb.message = crumb.message?.let(::scrubReport)
        crumb.data.entries.toList().forEach { (key, value) ->
            if (value is String) crumb.setData(key, scrubReport(value))
        }
    }
}

private const val COMMIT_TAG = "commit"
private const val SURFACE_TAG = "surface"

/**
 * The tag on the event that says why the last run ended, and its one value (`ExitReasons.android.kt`,
 * the names games-core's events carry too, so one Sentry search finds them in every game).
 */
internal const val EXIT_SOURCE_TAG = "exit.source"
internal const val EXIT_SOURCE = "exit-info"

/** The deal's address, as one context — the same three fields the web sends as `extra`. */
private const val DEAL_CONTEXT = "deal"

/** The prefix of every class this app's code is in — the one `CrashFrame.isOurs()` reads. */
private const val OUR_PACKAGE = "game.vinto."
