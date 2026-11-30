package game.vinto.app.crash

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import game.vinto.client.Vault
import io.sentry.Sentry
import io.sentry.SentryEvent
import io.sentry.SentryLevel
import io.sentry.protocol.Message

/**
 * Why the app's last run ended, sent to Sentry once at the next launch (AC-3 of the task
 * gulnya/perf-regression-and-field-metrics, the rules and names of games-core's `ExitReasons`, so
 * one Sentry search reads every game): on Android 11 (API 30) and later,
 * `ActivityManager.getHistoricalProcessExitReasons` keeps the reason the system recorded for each
 * ended process, and the memory it held then. Android 7 to 10 have no such record and send nothing;
 * Play vitals still covers them.
 *
 * One event per record not handled before: the timestamp of the newest record handled is kept in
 * the [Vault], and only later records are sent. The first launch with nothing kept takes only the
 * newest record, the last run, so an update does not send a phone's whole history at once. The
 * routine ends (the app closed itself, the player swiped it away or force-stopped it, an update or
 * a permission change restarted it) are handled but never sent: they say nothing about the app, and
 * every event counts against the org's 5,000 errors a month. Nor is a kill of a cached process (low
 * memory or any other reason but a crash or an ANR, while nothing of the app showed): it is how
 * Android ends most backgrounded apps, and a player never sees it.
 *
 * **Crashes and ANRs twice**: Sentry's own handlers already send a crash (fatal), a native crash
 * (the NDK, fatal) and an ANR (`AnrV2Integration`, error, from the same exit record). This event is
 * level info, tagged `exit.source:exit-info` and grouped by its own fingerprint, so it lands in
 * issues of its own ("Last run ended: crash" and so on) and never doubles a crash issue's count;
 * `!exit.source:exit-info` leaves only Sentry's own reports. It carries no surface and no deal
 * (`PhoneReports.kt`): it is made now, about a run that is over.
 *
 * Started where the SDK starts (`CrashPipe.android.kt`), after storage, on a thread of its own:
 * play never waits for it, and offline the SDK keeps the event on disk until it can send it.
 */
internal object ExitReasons {

    /** How many exit records are read: the last run, and a few more in case one had no screen. */
    const val MAX_RECORDS = 5

    /** The [Vault] key holding the newest exit record's timestamp handled, in ms since the epoch. */
    const val LAST_HANDLED_KEY = "vinto.exitReasons.lastHandledMs"

    const val KIND_TAG = "exit.kind"
    const val CODE_TAG = "exit.code"
    const val IMPORTANCE_TAG = "exit.importance"
    const val FINGERPRINT = "process-exit"

    private const val THREAD_NAME = "vinto-exit-reasons"

    /** Reads and sends on a thread of its own; called only where the SDK has started. */
    fun sendInBackground(context: Context, vault: Vault) {
        Thread({ context.sendExitReasons(vault) }, THREAD_NAME).start()
    }

    /** Never throws: a failure here must not end a run of its own, nor be reported as one. */
    private fun Context.sendExitReasons(vault: Vault) {
        runCatching {
            val handled = vault.read(LAST_HANDLED_KEY)?.toLongOrNull()
            val exits = exitsToReport(Build.VERSION.SDK_INT, handled) { readExitRecords() }
            exits.send.forEach { Sentry.captureEvent(exitEvent(it)) }
            exits.lastHandled?.let { if (it != handled) vault.write(LAST_HANDLED_KEY, it.toString()) }
        }
    }

    /**
     * API 30 and later only. `NewApi` is suppressed because [exitsToReport] calls this only there
     * (tested); the legacy gate's scan lists the calls, each behind that guard.
     */
    @SuppressLint("NewApi")
    private fun Context.readExitRecords(): List<ExitRecord> {
        val manager = getSystemService(ActivityManager::class.java) ?: return emptyList()
        return manager.getHistoricalProcessExitReasons(packageName, 0, MAX_RECORDS).map { info ->
            ExitRecord(
                timestampMs = info.timestamp,
                reason = info.reason,
                description = info.description,
                pssKb = info.pss,
                rssKb = info.rss,
                importance = info.importance,
            )
        }
    }
}

/** One `ApplicationExitInfo` as plain data, so the rules below need no ActivityManager. KB, as Android's. */
internal data class ExitRecord(
    val timestampMs: Long,
    val reason: Int,
    val description: String?,
    val pssKb: Long,
    val rssKb: Long,
    val importance: Int,
)

/** The four kinds an exit event names, as its `exit.kind` tag reads. */
internal enum class ExitKind(val tag: String) {
    LowMemory("low-memory"),
    Anr("anr"),
    Crash("crash"),
    Other("other"),
}

/** `ApplicationExitInfo`'s reason codes: compile-time constants, so nothing here needs API 30 to run. */
internal fun exitKindOf(reason: Int): ExitKind = when (reason) {
    ApplicationExitInfo.REASON_LOW_MEMORY -> ExitKind.LowMemory
    ApplicationExitInfo.REASON_ANR -> ExitKind.Anr
    ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE -> ExitKind.Crash
    else -> ExitKind.Other
}

/** The ends that say nothing about the app: handled, never sent. */
internal fun isRoutineExit(reason: Int): Boolean = reason in ROUTINE_EXITS

private val ROUTINE_EXITS = setOf(
    ApplicationExitInfo.REASON_EXIT_SELF,
    ApplicationExitInfo.REASON_USER_REQUESTED,
    ApplicationExitInfo.REASON_USER_STOPPED,
    ApplicationExitInfo.REASON_PERMISSION_CHANGE,
    ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE,
    ApplicationExitInfo.REASON_PACKAGE_UPDATED,
)

/**
 * A kill the player never saw: the process was cached (in the background, nothing of it on screen
 * nor heard) and ended for low memory or another system reason, not a crash or an ANR. Handled,
 * never sent: one a session would spend most of the org's error quota.
 */
internal fun isUnseenKill(record: ExitRecord): Boolean =
    record.importance >= ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED &&
        exitKindOf(record.reason) in UNSEEN_KINDS

private val UNSEEN_KINDS = setOf(ExitKind.LowMemory, ExitKind.Other)

/** What one launch sends, and the timestamp to keep afterwards (null: keep what is kept). */
internal data class ExitsToReport(val send: List<ExitRecord>, val lastHandled: Long?)

/**
 * The once-per-run rule. Below API 30 [read] is never called and nothing is sent. Otherwise the
 * records later than [handled], oldest first, or, with nothing handled yet, only the newest; the
 * routine ends and the unseen kills are left out of [ExitsToReport.send] but still move
 * [ExitsToReport.lastHandled], so no record is looked at twice.
 */
internal fun exitsToReport(sdkInt: Int, handled: Long?, read: () -> List<ExitRecord>): ExitsToReport {
    if (sdkInt < Build.VERSION_CODES.R) return ExitsToReport(emptyList(), handled)
    val records = read().sortedBy { it.timestampMs }
    val fresh = if (handled == null) records.takeLast(1) else records.filter { it.timestampMs > handled }
    val newest = fresh.lastOrNull()?.timestampMs ?: handled
    return ExitsToReport(fresh.filterNot { isRoutineExit(it.reason) || isUnseenKill(it) }, newest)
}

/**
 * The event for one exit record: level info, with a tag and a fingerprint of its own (see
 * [ExitReasons]). Tags: `exit.source` (always `exit-info`), `exit.kind` (low-memory, anr, crash,
 * other), `exit.code` (the raw `ApplicationExitInfo` reason), `exit.importance` (the process's
 * importance when it ended: 100 foreground, 125 foreground service, 200 visible, 400 cached).
 * Extras: the reason code and the system's description, `pss_kb` and `rss_kb` (KB, as Android
 * reports them), the importance and the exit's time in ms. The release and dist are the SDK's,
 * the running build's, which is the run that ended unless an update came between (a routine end,
 * not sent).
 */
internal fun exitEvent(record: ExitRecord): SentryEvent {
    val kind = exitKindOf(record.reason)
    return SentryEvent().apply {
        level = SentryLevel.INFO
        message = Message().apply { formatted = "Last run ended: ${kind.tag}" }
        fingerprints = listOf(ExitReasons.FINGERPRINT, kind.tag)
        setTag(EXIT_SOURCE_TAG, EXIT_SOURCE)
        setTag(ExitReasons.KIND_TAG, kind.tag)
        setTag(ExitReasons.CODE_TAG, record.reason.toString())
        setTag(ExitReasons.IMPORTANCE_TAG, record.importance.toString())
        setExtra("reason_code", record.reason)
        setExtra("description", record.description.orEmpty())
        setExtra("pss_kb", record.pssKb)
        setExtra("rss_kb", record.rssKb)
        setExtra("importance", record.importance)
        setExtra("exit_timestamp_ms", record.timestampMs)
    }
}
