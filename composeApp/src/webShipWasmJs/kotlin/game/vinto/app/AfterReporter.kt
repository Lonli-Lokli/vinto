package game.vinto.app

/**
 * What the web client starts once its crash reporter is installed: nothing.
 *
 * This is the version every web build compiles except the web proof's, which builds
 * `src/webProofWasmJs` in its place under `-Pvinto.webProof=true` (`composeApp/build.gradle.kts`,
 * vinto/sentry-7817278407-original-failure). Chosen at build time so that the client that ships
 * carries no proof code and no proof string, and `Main.kt` is the same in both.
 */
internal fun afterReporterInstalled() = Unit
