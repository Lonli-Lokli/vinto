package game.vinto.app.crash

import android.app.ApplicationExitInfo
import io.sentry.SentryLevel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Why the last run ended (AC-3 of the task gulnya/perf-regression-and-field-metrics), on fake exit
 * records: the rules take plain data, so no ActivityManager and no Sentry start. The same cases as
 * games-core's `ExitReasonsHostTest`.
 */
class ExitReasonsHostTest {

    private fun record(
        reason: Int,
        at: Long = NOW,
        importance: Int = FOREGROUND,
    ) = ExitRecord(
        timestampMs = at,
        reason = reason,
        description = "fake $reason",
        pssKb = PSS_KB,
        rssKb = RSS_KB,
        importance = importance,
    )

    private fun eventFor(reason: Int) = exitEvent(record(reason))

    private fun assertEventNames(reason: Int, kind: String) {
        val event = eventFor(reason)
        assertEquals(kind, event.getTag(ExitReasons.KIND_TAG))
        assertEquals(reason.toString(), event.getTag(ExitReasons.CODE_TAG))
        assertEquals("Last run ended: $kind", event.message?.formatted)
        assertEquals(listOf(ExitReasons.FINGERPRINT, kind), event.fingerprints)
    }

    @Test
    fun aLowMemoryKillIsNamedLowMemory() = assertEventNames(ApplicationExitInfo.REASON_LOW_MEMORY, "low-memory")

    @Test
    fun anAnrIsNamedAnr() = assertEventNames(ApplicationExitInfo.REASON_ANR, "anr")

    @Test
    fun aCrashIsNamedCrash() = assertEventNames(ApplicationExitInfo.REASON_CRASH, "crash")

    @Test
    fun aNativeCrashIsNamedCrash() = assertEventNames(ApplicationExitInfo.REASON_CRASH_NATIVE, "crash")

    @Test
    fun anyOtherReasonIsNamedOther() {
        assertEventNames(ApplicationExitInfo.REASON_SIGNALED, OTHER)
        assertEventNames(ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE, OTHER)
        assertEventNames(ApplicationExitInfo.REASON_OTHER, OTHER)
        assertEventNames(ApplicationExitInfo.REASON_UNKNOWN, OTHER)
    }

    @Test
    fun theEventCarriesTheMemoryHeldAndTheRawReason() {
        val event = eventFor(ApplicationExitInfo.REASON_LOW_MEMORY)
        assertEquals(PSS_KB, event.getExtra("pss_kb"))
        assertEquals(RSS_KB, event.getExtra("rss_kb"))
        assertEquals(FOREGROUND, event.getExtra("importance"))
        assertEquals(FOREGROUND.toString(), event.getTag(ExitReasons.IMPORTANCE_TAG))
        assertEquals(ApplicationExitInfo.REASON_LOW_MEMORY, event.getExtra("reason_code"))
        assertEquals("fake ${ApplicationExitInfo.REASON_LOW_MEMORY}", event.getExtra("description"))
        assertEquals(NOW, event.getExtra("exit_timestamp_ms"))
        assertNull(event.release, "the release is the SDK's, `vinto@` and the version, with its dist")
    }

    /**
     * Sentry's own crash (fatal) and ANR (error) reports stay apart from these: info, with the tag
     * `PhoneReports.kt` reads to leave the surface and the deal off.
     */
    @Test
    fun theEventIsInfoAndTaggedApartFromSentrysOwnCrashReports() {
        val event = eventFor(ApplicationExitInfo.REASON_CRASH)
        assertEquals(SentryLevel.INFO, event.level)
        assertEquals(EXIT_SOURCE, event.getTag(EXIT_SOURCE_TAG))
        assertEquals("exit.source", EXIT_SOURCE_TAG, "games-core's name, so one search reads every game")
        assertEquals("exit-info", EXIT_SOURCE)
    }

    /** Android 7 to 10 have no exit records; the reader is never called there. */
    @Test
    fun belowApi30NothingIsReadOrSent() {
        for (sdk in API_24..API_29) {
            val exits = exitsToReport(sdk, handled = null) { fail("read on API $sdk") }
            assertTrue(exits.send.isEmpty())
            assertNull(exits.lastHandled)
        }
        val kept = exitsToReport(API_29, handled = NOW) { fail("read on API 29") }
        assertEquals(NOW, kept.lastHandled)
    }

    @Test
    fun onApi30TheLastRunIsRead() {
        val exits = exitsToReport(API_30, handled = null) { listOf(record(ApplicationExitInfo.REASON_ANR)) }
        assertEquals(listOf(ApplicationExitInfo.REASON_ANR), exits.send.map { it.reason })
        assertEquals(NOW, exits.lastHandled)
    }

    /** Once per run: a record at or before the kept timestamp is never sent again. */
    @Test
    fun onlyRecordsLaterThanTheLastHandledAreSent() {
        val records = listOf(
            record(ApplicationExitInfo.REASON_CRASH, at = NOW + 2),
            record(ApplicationExitInfo.REASON_LOW_MEMORY, at = NOW + 1),
            record(ApplicationExitInfo.REASON_ANR, at = NOW),
            record(ApplicationExitInfo.REASON_CRASH_NATIVE, at = NOW - 1),
        )
        val exits = exitsToReport(API_30, handled = NOW) { records }
        assertEquals(
            listOf(ApplicationExitInfo.REASON_LOW_MEMORY, ApplicationExitInfo.REASON_CRASH),
            exits.send.map { it.reason },
        )
        assertEquals(NOW + 2, exits.lastHandled)

        val again = exitsToReport(API_30, handled = exits.lastHandled) { records }
        assertTrue(again.send.isEmpty())
        assertEquals(NOW + 2, again.lastHandled)
    }

    /** With nothing kept (the first launch with this code), only the last run, not the phone's history. */
    @Test
    fun withNothingHandledOnlyTheNewestRecordIsSent() {
        val records = listOf(
            record(ApplicationExitInfo.REASON_CRASH, at = NOW - 2),
            record(ApplicationExitInfo.REASON_LOW_MEMORY, at = NOW),
            record(ApplicationExitInfo.REASON_ANR, at = NOW - 1),
        )
        val exits = exitsToReport(API_30, handled = null) { records }
        assertEquals(listOf(ApplicationExitInfo.REASON_LOW_MEMORY), exits.send.map { it.reason })
        assertEquals(NOW, exits.lastHandled)
    }

    /** A routine end (the player swiped the app away, an update) moves the timestamp but sends nothing. */
    @Test
    fun aRoutineEndIsHandledButNotSent() {
        assertTrue(isRoutineExit(ApplicationExitInfo.REASON_USER_REQUESTED))
        assertTrue(isRoutineExit(ApplicationExitInfo.REASON_PACKAGE_UPDATED))
        assertFalse(isRoutineExit(ApplicationExitInfo.REASON_LOW_MEMORY))
        assertFalse(isRoutineExit(ApplicationExitInfo.REASON_OTHER))
        val exits = exitsToReport(API_30, handled = NOW - 1) {
            listOf(record(ApplicationExitInfo.REASON_USER_REQUESTED))
        }
        assertTrue(exits.send.isEmpty())
        assertEquals(NOW, exits.lastHandled)
    }

    /** A cached app killed in the background is not sent; seen by the player, or a crash or ANR, it is. */
    @Test
    fun aKillOfACachedAppIsHandledButNotSent() {
        val cached = listOf(
            record(ApplicationExitInfo.REASON_LOW_MEMORY, at = NOW - 1, importance = CACHED),
            record(ApplicationExitInfo.REASON_OTHER, at = NOW, importance = CACHED),
        )
        val exits = exitsToReport(API_30, handled = NOW - 2) { cached }
        assertTrue(exits.send.isEmpty())
        assertEquals(NOW, exits.lastHandled)
        assertFalse(isUnseenKill(record(ApplicationExitInfo.REASON_LOW_MEMORY, importance = PERCEPTIBLE)))
        assertFalse(isUnseenKill(record(ApplicationExitInfo.REASON_CRASH, importance = CACHED)))
        assertFalse(isUnseenKill(record(ApplicationExitInfo.REASON_ANR, importance = CACHED)))
    }

    @Test
    fun noRecordsKeepTheTimestamp() {
        val exits = exitsToReport(API_30, handled = NOW) { emptyList() }
        assertTrue(exits.send.isEmpty())
        assertEquals(NOW, exits.lastHandled)
    }

    private companion object {
        /** The name every reason outside the named ones gets. */
        const val OTHER = "other"

        const val NOW = 1_763_600_000_000L
        const val PSS_KB = 212_345L
        const val RSS_KB = 301_234L
        const val FOREGROUND = 100
        const val PERCEPTIBLE = 230
        const val CACHED = 400
        const val API_24 = 24
        const val API_29 = 29
        const val API_30 = 30
    }
}
