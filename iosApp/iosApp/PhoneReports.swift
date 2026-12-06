import ComposeApp
import Foundation
import Sentry

/// Vinto's iOS reports through `sentry-cocoa`, with the portfolio's settings (games-core's `CrashReports.swift`)
/// and Vinto's own rules about what may leave, the mirror of Android's `PhoneReports.kt` (design D3, D5).
enum PhoneReports {
    /// What a report names its build by, read from Kotlin's build (`CrashBridge`), as the hand-built reporter did.
    struct Build {
        let dsn: String
        let releaseName: String
        let dist: String
        let environment: String
        let commit: String
    }

    /// The share of launches traced: games-core's number, from the same arithmetic (gulnya's
    /// kirunak/tasks/perf-regression-and-field-metrics/notes.md, "Sample rates (S-7)"). Lower it with games-core's.
    static let tracesSampleRate: Double = 1.0

    /// The MetricKit metric reports sent: every one sentry-cocoa has (`.all`, so a report a later version adds comes
    /// with the bump that brings it), less the ones Vinto has nothing to report in. It asks for no location and draws
    /// nothing for the screen's brightness, so those reports would be zeros at quota cost. Unlike the games on
    /// games-core, Vinto plays online: the network and cellular-condition reports stay, the cost of a table in
    /// bytes and in bad signal.
    static let metricReports: Set<SentryMetricKit.MetricReport> = .all.subtracting([
        .locationBestAccuracyTime,
        .locationBestAccuracyForNavigationTime,
        .locationNearestTenMetersTime,
        .locationHundredMetersTime,
        .locationKilometerTime,
        .locationThreeKilometersTime,
        .appTimeBackgroundLocation,
        .displayAveragePixelLuminance
    ])

    /// The tag a fatal Kotlin report captured by hand carries (`KotlinReports`), so the crash the SDK itself wrote,
    /// if there ever is one, is not sent twice: the KMP SDK's `dropKotlinCrashEvent` (design D4).
    static let kotlinCrashedTag: String = "vinto.kotlin_crashed"

    /// Starts the SDK and the bridge, on a phone only: Kotlin's `isEmulatedDevice` is the gate both phones ask
    /// (design D3), and a build without a DSN starts nothing. Called from `iOSApp.init`, after the first-frame
    /// warm-up and before the first view, which is where Kotlin installs its half (`Crashes.install`). The Capture
    /// build starts nothing at all.
    static func start() {
        // The capture build never sends a report (CLAUDE.md, "The capture build"), and the DSN is compiled into every
        // build, so the emulator and DSN gate below would let a Capture build on a phone start sentry-cocoa. The gate
        // is here rather than at the call, so no caller can miss it. Held by Scripts/capture-sends-no-report.test.mjs.
        #if CAPTURE
        return
        #endif
        let bridge: CrashBridge = .shared
        guard !bridge.emulated, !bridge.dsn.isEmpty else {
            return
        }
        let build: Build = .init(
            dsn: bridge.dsn,
            releaseName: bridge.releaseName,
            dist: bridge.dist,
            environment: bridge.environment,
            commit: bridge.commit
        )
        SentrySDK.start { options in
            configure(options, build: build) { CrashBridge.shared.scrub(text: $0) }
        }
        KotlinReports.register()
    }

    /// Vinto's settings, which the tests read back without starting the SDK.
    static func configure(_ options: Options, build: Build, scrub: @escaping @Sendable (String) -> String) {
        options.dsn = build.dsn
        options.releaseName = build.releaseName
        options.dist = build.dist
        options.environment = build.environment
        let commit: String = build.commit
        options.initialScope = { scope in
            scope.setTag(value: commit, key: "commit")
            return scope
        }

        // Nothing identifying (D5): no user, no IP inferred (`infer_ip` "never"), and no sessions, whose every
        // envelope carries the installation id as `did` and never passes through `beforeSend`.
        options.sendDefaultPii = false
        options.enableAutoSessionTracking = false
        // In sentry-cocoa 9 `beforeSend` sees transactions too, so one rule covers both (D5).
        options.beforeSend = { event in scrubbed(event, scrub: scrub) }

        // games-core's block: launches traced, MetricKit's diagnostics and metric reports. App hangs stay at the
        // SDK's default, as in every game.
        options.tracesSampleRate = NSNumber(value: tracesSampleRate)
        options.enableMetricKit = true
        options.experimental.metrickit.enabledMetricReports = metricReports

        // No profiling and no replay: nothing a release is compared by, and a replay is the screen.
        options.configureProfiling = nil
        options.sessionReplay.sessionSampleRate = 0
        options.sessionReplay.onErrorSampleRate = 0

        // A request's URL can carry a room code: no breadcrumb of it, no span, no failed-request event.
        options.enableNetworkBreadcrumbs = false
        options.enableNetworkTracking = false
        options.enableCaptureFailedRequests = false
    }

    /// The event as it may leave, or nil for one that must not (D4, D5): `PhoneReports.kt`'s rules on iOS.
    ///
    /// Clears the user (the SDK sets the installation id as `user.id` before this runs), the server name, the
    /// device's id and name, the per-install `device_app_hash`, the `culture` context and the breadcrumbs, and runs
    /// Kotlin's `scrubReport` over every message and exception value, where a room code can travel.
    static func scrubbed(_ event: Event, scrub: (String) -> String) -> Event? {
        if event.level == .fatal, event.tags?[kotlinCrashedTag] != nil {
            return nil
        }
        event.user = nil
        event.serverName = nil
        event.breadcrumbs = nil
        var context: [String: [String: Any]] = event.context ?? [:]
        context["culture"] = nil
        context["device"]?["id"] = nil
        context["device"]?["name"] = nil
        context["app"]?["device_app_hash"] = nil
        event.context = context
        if let message = event.message {
            let clean: SentryMessage = .init(formatted: scrub(message.formatted))
            clean.message = message.message.map(scrub)
            clean.params = message.params
            event.message = clean
        }
        event.exceptions?.forEach { exception in
            exception.value = exception.value.map(scrub)
        }
        return event
    }
}
