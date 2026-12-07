package game.vinto.app

import com.sun.net.httpserver.HttpServer
import game.vinto.app.crash.Crashes
import game.vinto.app.proof.WebProof
import game.vinto.client.MemoryVault
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A coroutine whose handler throws while handling its failure is reported once, with both
 * failures in it (vinto/sentry-7817278407-original-failure).
 *
 * Sentry 7817278407 came from the web as `Exception while trying to handle coroutine exception`
 * and nothing more. That wrapper is kotlinx.coroutines saying a handler threw: what the handler
 * threw is its cause and the failure it was handed is suppressed beside it. The web proof's
 * trigger (`WebProof.coroutineHandlerThrows`) makes exactly that, and this runs it on the desktop
 * through the app's real path: `Crashes.install` as an entry point calls it, the JVM's default
 * handler it wraps, the envelope it builds and the POST it makes, answered by a local server that
 * stands in for Sentry and keeps every body it is sent.
 *
 * The trigger runs on `Dispatchers.Default`, whose threads carry no handler of their own, so the
 * failure reaches the default handler the reporter installed rather than one a test runner set on
 * its own thread. Joining the job is enough to wait for the report: the coroutine hands its
 * failure on before its job completes, and the reporter holds that thread until the POST is done.
 */
class ACoroutineWhoseHandlerThrowsIsReportedWholeTest {

    /** Every envelope the stand-in for Sentry was sent, in the order they came. */
    private val received = CopyOnWriteArrayList<String>()

    private val sentry: HttpServer =
        HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
            createContext("/") { exchange ->
                received += exchange.requestBody.readBytes().decodeToString()
                exchange.sendResponseHeaders(ACCEPTED, NO_BODY)
                exchange.close()
            }
            start()
        }

    /** The JVM's handler before the reporter wrapped it, put back after, as `Crashes.forget` does not. */
    private val previous: Thread.UncaughtExceptionHandler? = Thread.getDefaultUncaughtExceptionHandler()

    @AfterTest
    fun putTheProcessBack() {
        sentry.stop(0)
        Thread.setDefaultUncaughtExceptionHandler(previous)
        Crashes.forget()
    }

    @Test
    fun aHandlerThatThrowsSendsOneReportCarryingBothFailures() {
        Crashes.install(
            scope = CoroutineScope(Dispatchers.Unconfined),
            // Empty, so the only envelope sent is the one this test makes: a vault on disk could
            // hold a crash another run left pending, and install sends that first.
            vault = MemoryVault(),
            dsn = "http://proofkey@127.0.0.1:${sentry.address.port}/1",
            emulated = false,
        )

        runBlocking { WebProof.coroutineHandlerThrows(Dispatchers.Default).join() }

        assertEquals(1, received.size, "the trigger was reported ${received.size} times; it must be exactly once")

        val chain = exceptions(received.single())
        for (message in listOf(JOB_FAILED, HANDLER_FAILED)) {
            val failure = chain.firstOrNull { it.text("value")?.contains(message) == true }
            assertNotNull(failure, "the report lost `$message`; it holds ${chain.map { it.text("value") }}")
            assertTrue(
                failure.frames().any { OWN_FRAME in it },
                "`$message` was reported without the trigger's own frames: ${failure.frames()}",
            )
        }
    }

    private fun exceptions(envelope: String): List<JsonObject> =
        Json.parseToJsonElement(envelope.lines()[2])
            .jsonObject
            .getValue("exception")
            .jsonObject
            .getValue("values")
            .jsonArray
            .map { it.jsonObject }

    private fun JsonObject.text(key: String): String? = get(key)?.jsonPrimitive?.content

    private fun JsonObject.frames(): List<String> =
        get("stacktrace")?.jsonObject?.get("frames")?.jsonArray?.map { it.toString() }.orEmpty()

    private companion object {
        /** What the trigger's coroutine throws. The trigger (S-3) must throw these words. */
        const val JOB_FAILED = "vinto web proof: the job fell over"

        /** What the trigger's handler throws while it handles that. */
        const val HANDLER_FAILED = "vinto web proof: the handler fell over"

        /** How a frame in the trigger's own file reads in the envelope. */
        const val OWN_FRAME = """"filename":"WebProof.kt""""

        const val ACCEPTED = 200

        /** `sendResponseHeaders`' word for a response with no body. */
        const val NO_BODY = -1L
    }
}
