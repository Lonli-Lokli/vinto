package game.vinto.app.proof

import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/**
 * The web proof's trigger: a coroutine that fails, under a handler that throws while handling it
 * (vinto/sentry-7817278407-original-failure). That is the shape Sentry 7817278407 reported from
 * the web as `Exception while trying to handle coroutine exception` with nothing else, and the
 * proof is that the app's report of it now carries both failures.
 *
 * Plain common Kotlin, so the desktop's tests run the very code a proof build puts on the web.
 * It is compiled into those tests, and into the web only under `-Pvinto.webProof=true`
 * (`composeApp/build.gradle.kts`); a published dist is checked for [MARKER] by
 * `tools/web-proof-check.mjs`.
 *
 * It reports nothing itself. The failure goes where a real one goes: kotlinx.coroutines wraps the
 * handler's throw, with the job's failure suppressed under it, and hands that to the platform's
 * last resort (the thread's uncaught handler on the JVM, the window's `error` event in a browser),
 * where the reporter `Crashes.install` set up is listening. A call to `Crashes.report` here would
 * prove only that the call works, and would send the failure twice.
 */
object WebProof {

    /**
     * The string a dist is searched for; the Node check holds the same one.
     *
     * Read at run time, as the coroutine's name, because a constant nobody reads is inlined away
     * and would never reach the bundle the check searches.
     */
    const val MARKER = "vinto-web-proof-5c1e"

    /** What the coroutine throws: the failure the handler is handed. */
    internal const val JOB_FAILED = "vinto web proof: the job fell over"

    /** What the handler throws while it handles [JOB_FAILED]. */
    internal const val HANDLER_FAILED = "vinto web proof: the handler fell over"

    /**
     * Starts the failing coroutine in [context] and returns its job, which completes only after
     * the failure has been handed on.
     *
     * Under a `SupervisorJob`, made a child of any job in [context], because only a supervised
     * coroutine handles its own failure: under a plain job the failure would go to the parent,
     * and the handler, the half that throws, would never run.
     */
    fun coroutineHandlerThrows(context: CoroutineContext = EmptyCoroutineContext): Job {
        val scope = CoroutineScope(
            context + SupervisorJob(parent = context[Job]) + CoroutineName(MARKER) + HandlerThatFallsOver,
        )
        return scope.launch { error(JOB_FAILED) }
    }
}

/**
 * The handler that throws, as a declaration of this file rather than the `CoroutineExceptionHandler { }`
 * builder: the builder's lambda can be reported under the library's file, and the proof needs both
 * failures' frames to name this one.
 */
private object HandlerThatFallsOver : CoroutineExceptionHandler {

    override val key: CoroutineContext.Key<*> get() = CoroutineExceptionHandler

    override fun handleException(context: CoroutineContext, exception: Throwable) {
        error(WebProof.HANDLER_FAILED)
    }
}
