package game.vinto.app.crash

import io.sentry.android.core.SentryAndroidOptions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Android's own Sentry switches, read back without starting Sentry (AC-2 of the task
 * gulnya/perf-regression-and-field-metrics): app start and slow and frozen frames, the same three
 * as games-core's `CrashReportsOptionsHostTest`, and no picture of the screen.
 */
class AndroidSentryOptionsHostTest {

    /** As `CrashPipe.android.kt` builds them: the shared options, then Android's own. */
    private fun configured() = SentryAndroidOptions().also { options ->
        vintoSentryOptions(
            options = options,
            build = SdkBuild(
                dsn = DSN,
                version = "1.5",
                buildNumber = "694",
                commit = "70f1ae9a",
                environment = "production",
            ),
            surface = { CrashSurface.MENU },
            place = { CrashPlace() },
        )
        vintoAndroidOptions(options)
    }

    @Test
    fun appStartIsMeasuredOnEveryActivityLoad() {
        val options = configured()
        assertTrue(options.isEnableAutoActivityLifecycleTracing, "no ui.load transaction to carry the app start")
        assertTrue(options.isEnablePerformanceV2, "the cold start's spans are the old, rougher ones")
    }

    @Test
    fun slowAndFrozenFramesAreTracked() = assertTrue(configured().isEnableFramesTracking)

    /** App start and frames ride on traces: without them the three switches above send nothing. */
    @Test
    fun theyRideOnTracesAtThePortfoliosRate() {
        val options = configured()
        assertTrue(options.isTracingEnabled, "app start and frames have no trace to ride on")
        assertEquals(TRACES_SAMPLE_RATE, options.tracesSampleRate)
    }

    /** Either can show a room code. */
    @Test
    fun noPictureOfTheScreenAndNoTreeOfIt() {
        val options = configured()
        assertFalse(options.isAttachScreenshot, "a screenshot rides along")
        assertFalse(options.isAttachViewHierarchy, "the view hierarchy rides along")
    }

    /** Still no sessions: each would carry the install's id (design D5). */
    @Test
    fun tracingBringsNoSessions() = assertFalse(configured().isEnableAutoSessionTracking)

    private companion object {
        const val DSN = "https://abc123@o1.ingest.us.sentry.io/456"
    }
}
