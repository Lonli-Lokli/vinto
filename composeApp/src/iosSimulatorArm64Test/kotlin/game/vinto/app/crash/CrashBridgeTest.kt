package game.vinto.app.crash

import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.getStackTraceAddresses
import kotlin.native.getUnhandledExceptionHook
import kotlin.native.setUnhandledExceptionHook
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The value Kotlin hands Swift for `sentry-cocoa` (design D4, task 3.4), on the simulator, where
 * Kotlin/Native's own stack and its own hook are the real ones.
 *
 * What Swift does with the value is `iosAppTests`' and, for what only a device shows, the read-back
 * of section 5.
 */
@OptIn(ExperimentalNativeApi::class)
class CrashBridgeTest {

    private val dsn = "https://public@o1.ingest.sentry.io/2"
    private val place = CrashPlace(gameId = "g-1", round = 2, turn = 7)

    @AfterTest
    fun forget() {
        CrashBridge.sink = null
    }

    @Test
    fun aThrownExceptionStartsAtItsThrowSiteWithNoConstructorFrame() {
        val error = caught { throwHere() }
        val frames = throwSite(error::class.qualifiedName, namedFrames(error))

        assertTrue(frames.isNotEmpty(), "no frames")
        assertTrue(frames.first().functions.any { "throwHere" in it }, "top: ${frames.first().functions}")
        assertTrue(
            frames.none { frame -> frame.functions.any { "Throwable#<init>" in it || "Exception#<init>" in it } },
            "a constructor frame: ${frames.take(TOP).map { it.functions }}",
        )
        val bridged = bridgedReport(error, fatal = false, CrashSurface.SOLO, place).chain.single()
        assertEquals(ISE, bridged.type)
        assertEquals("boom", bridged.message)
        assertEquals(frames.map { it.address }, bridged.frames.map { it.address })
    }

    @Test
    fun aCauseArrivesAsTheSecondEntry() {
        val error = caught { throwWrapped() }

        val chain = bridgedReport(error, fatal = false, CrashSurface.ONLINE, place).chain

        assertEquals(listOf("kotlin.IllegalArgumentException", ISE), chain.map { it.type })
        assertEquals(listOf("wrapped", "boom"), chain.map { it.message })
        assertTrue(chain.all { it.frames.isNotEmpty() })
    }

    @Test
    fun theInAppFlagIsOursForGameVintoAndNotForTheStandardLibrary() {
        // `first()` is not inline, so the standard library throws from a frame of its own, below
        // this file's.
        val error = caught { emptyList<Int>().first() }
        val frames = throwSite(error::class.qualifiedName, namedFrames(error))
        val bridged = bridgedReport(error, fatal = false, CrashSurface.MENU, place).chain.single()

        assertTrue(frames.first().functions.any { "kotlin.collections" in it }, "top: ${frames.first().functions}")
        assertFalse(bridged.frames.first().ours)
        val caller = frames.indexOfFirst { frame -> frame.functions.any { "CrashBridgeTest" in it } }
        assertTrue(caller > 0, "no frame of this test: ${frames.take(TOP).map { it.functions }}")
        assertTrue(bridged.frames[caller].ours)
    }

    @Test
    fun aLineThatMatchesNoAddressDropsNothing() {
        val frames = namedFrames(
            addresses = listOf(0x1000L, 0x2000L),
            lines = listOf("0   Vinto   0x0000000000000abc kfun:kotlin.Throwable#<init>(){} + 4"),
        )

        assertEquals(listOf(0x1000L, 0x2000L), throwSite(ISE, frames).map { it.address })
    }

    @Test
    fun theLinesPrintTheAddressMinusOne() {
        val frames = namedFrames(
            addresses = listOf(0x1001L, 0x2001L, 0x3001L),
            lines = listOf(
                "0   Vinto   0x0000000000001000 kfun:kotlin.Throwable#<init>(kotlin.String?){} + 8",
                "1   Vinto   0x0000000000002000 kfun:kotlin.IllegalStateException#<init>(kotlin.String?){} + 8",
                "2   Vinto   0x0000000000003000 kfun:game.vinto.app.Table#deal(){} + 40",
            ),
        )

        val site = throwSite(ISE, frames)

        assertEquals(listOf(0x3001L), site.map { it.address })
        assertTrue(site.single().ours)
    }

    @Test
    fun aReportIsNotFatalAndTheHookIs() {
        val reports = mutableListOf<BridgedReport>()
        CrashBridge.register { reports += it }
        val previous = getUnhandledExceptionHook()
        try {
            val report = assertNotNull(startBridge(dsn, { CrashSurface.LESSON }, { place }))
            report(IllegalStateException("handled"))
            assertNotNull(getUnhandledExceptionHook()).invoke(IllegalStateException("fatal"))
        } finally {
            setUnhandledExceptionHook(previous)
        }

        assertEquals(listOf(false, true), reports.map { it.fatal })
        assertEquals(listOf("handled", "fatal"), reports.map { it.chain.first().message })
        assertTrue(reports.all { it.surface == "LESSON" && it.gameId == "g-1" && it.round == 2 && it.turn == 7 })
    }

    @Test
    fun nothingStartsWithoutSwiftOrWithoutADsn() {
        assertNull(startBridge(dsn, { CrashSurface.MENU }, { place }))
        CrashBridge.register { }
        assertNull(startBridge("not a dsn", { CrashSurface.MENU }, { place }))
    }

    private fun namedFrames(error: Throwable): List<NamedFrame> =
        namedFrames(error.getStackTraceAddresses(), error.getStackTrace().asList())

    private fun caught(block: () -> Unit): Throwable =
        assertNotNull(runCatching(block).exceptionOrNull(), "nothing was thrown")

    private fun throwHere(): Nothing = throw IllegalStateException("boom")

    private fun throwWrapped(): Nothing = try {
        throwHere()
    } catch (error: IllegalStateException) {
        throw IllegalArgumentException("wrapped", error)
    }

    private companion object {
        /** How many frames a failure message shows. */
        const val TOP = 8

        /** The type the bridge names for the error thrown here. */
        const val ISE = "kotlin.IllegalStateException"
    }
}
