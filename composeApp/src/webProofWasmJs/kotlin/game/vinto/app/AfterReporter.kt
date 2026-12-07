package game.vinto.app

import game.vinto.app.proof.WebProof
import kotlinx.browser.window

/**
 * What the web proof's build starts once its crash reporter is installed: the proof's crash, when
 * the page was opened with `?proof=coroutine` (vinto/sentry-7817278407-original-failure).
 *
 * Compiled only under `-Pvinto.webProof=true`, in place of `src/webShipWasmJs`'s version, which
 * starts nothing (`composeApp/build.gradle.kts`). Two files for one function rather than a
 * registry the proof adds itself to, because Kotlin/Wasm initialises a file's top-level
 * properties only when something in that file is first used, so a file that only registers
 * itself would never run; choosing the file at build time leaves nothing to chance in the
 * browser, and `Main.kt` holds no trace of the proof.
 *
 * The address is read once, at start-up, and asking for the proof is the only way it runs: a
 * proof build opened without the query is the ordinary game.
 */
internal fun afterReporterInstalled() {
    if (PROOF_ASKED in window.location.search.removePrefix("?").split('&')) {
        WebProof.coroutineHandlerThrows()
    }
}

/** The query that asks for the crash; a parameter of its own, whatever else the address carries. */
private const val PROOF_ASKED = "proof=coroutine"
