package game.vinto.app.crash

import io.sentry.android.core.SentryAndroidOptions

/**
 * Android's own switches, which the SDK's JVM core does not have and so `PhoneReports.kt` cannot
 * set. Called beside `vintoSentryOptions` in the one call that starts the SDK, and read back by
 * `AndroidSentryOptionsHostTest` without starting it.
 *
 * No picture of the screen and no tree of what is on it, either of which can show a room code.
 * Both are off by default in 8.55.0; said here so a future default cannot turn them on.
 *
 * Performance (AC-2 of the task gulnya/perf-regression-and-field-metrics, the same three switches
 * as games-core's `CrashReports.configure`): app start and slow and frozen frames ride on the
 * traces `vintoSentryOptions` turns on.
 * - `isEnableAutoActivityLifecycleTracing` makes a `ui.load` transaction for each Activity, and "by
 *   default, app start data is attached as spans to the first transaction" (cold and warm start).
 * - `isEnablePerformanceV2`: "Cold app start spans will provide more accurate timings", with the
 *   Application and Activity startup times; process-start timing on Android 7.0 (API 24, the
 *   floor) and later.
 * - `isEnableFramesTracking`: "Frames Tracking, which is used to report slow and frozen frames",
 *   two measurements on the Activity transactions, Android 7.0 and later.
 * All three are sentry-android 8.55.0's defaults already; set here so the test holds them and a
 * later SDK that changes a default cannot quietly drop one. The manifest removes the SDK's
 * `SentryPerformanceProvider`, as games-core's does: `SentryAndroid.init` registers the app-start
 * callbacks itself (`AppStartMetrics.registerLifecycleCallbacks`, read from the 8.55.0 bytecode).
 * Sources: https://docs.sentry.io/platforms/android/tracing/instrumentation/automatic-instrumentation/
 * and `SentryAndroidOptions.java` at https://github.com/getsentry/sentry-java/tree/8.55.0.
 */
internal fun vintoAndroidOptions(options: SentryAndroidOptions) {
    options.isAttachScreenshot = false
    options.isAttachViewHierarchy = false

    options.isEnableAutoActivityLifecycleTracing = true
    options.isEnablePerformanceV2 = true
    options.isEnableFramesTracking = true
}
