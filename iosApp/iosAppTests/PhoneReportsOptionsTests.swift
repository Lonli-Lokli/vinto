@testable import Vinto
import Sentry
import XCTest

/// Vinto's sentry-cocoa settings and its `beforeSend`, read back without starting the SDK (design D3, D5), and the
/// fatal path's stack and reason (D4). What only a phone shows is the read-back of the change's section 5.
final class PhoneReportsOptionsTests: XCTestCase {
    private let build = PhoneReports.Build(
        dsn: "https://public@o1.ingest.sentry.io/2",
        releaseName: "vinto@1.5",
        dist: "321",
        environment: "production",
        commit: "abc1234"
    )

    private func configured() -> Options {
        let options = Options()
        PhoneReports.configure(options, build: build) { $0.replacingOccurrences(of: "ROOM42", with: "<redacted>") }
        return options
    }

    func testTheBuildNamesTheRelease() {
        let options = configured()
        XCTAssertEqual(options.dsn, build.dsn)
        XCTAssertEqual(options.releaseName, "vinto@1.5")
        XCTAssertEqual(options.dist, "321")
        XCTAssertEqual(options.environment, "production")
        XCTAssertEqual(options.initialScope(Scope()).serialize()["tags"] as? [String: String], ["commit": "abc1234"])
    }

    func testMetricKitAndTracesAreGamesCores() {
        let options = configured()
        XCTAssertEqual(options.tracesSampleRate, 1.0)
        XCTAssertTrue(options.enableMetricKit)
        XCTAssertEqual(options.experimental.metrickit.enabledMetricReports, PhoneReports.metricReports)
        XCTAssertFalse(PhoneReports.metricReports.contains(.locationKilometerTime))
        XCTAssertTrue(PhoneReports.metricReports.contains(.networkWifiDownload))
        XCTAssertTrue(PhoneReports.metricReports.contains(.displayAveragePixelLuminance) == false)
    }

    func testHangsAtTheDefaultAndNoProfilingNoReplayNoSessions() {
        let options = configured()
        XCTAssertEqual(options.enableAppHangTracking, Options().enableAppHangTracking)
        XCTAssertNil(options.configureProfiling)
        XCTAssertEqual(options.sessionReplay.sessionSampleRate, 0)
        XCTAssertEqual(options.sessionReplay.onErrorSampleRate, 0)
        XCTAssertFalse(options.enableAutoSessionTracking)
        XCTAssertFalse(options.sendDefaultPii)
        XCTAssertFalse(options.enableNetworkBreadcrumbs)
        XCTAssertFalse(options.enableNetworkTracking)
        XCTAssertFalse(options.enableCaptureFailedRequests)
    }

    func testBeforeSendLeavesNothingIdentifying() throws {
        let event = Event(level: .error)
        event.user = User(userId: "install-id")
        event.serverName = "phone"
        event.breadcrumbs = [Breadcrumb(level: .info, category: "ui")]
        event.context = [
            "device": ["id": "d", "name": "n", "model": "iPhone18,2"],
            "app": ["device_app_hash": "h", "app_version": "1.5"],
            "culture": ["timezone": "Europe/Minsk"],
        ]
        event.message = SentryMessage(formatted: "joined ROOM42")
        let exception = Exception(value: "room ROOM42 closed", type: "kotlin.IllegalStateException")
        event.exceptions = [exception]

        let sent = try XCTUnwrap(configured().beforeSend?(event))

        XCTAssertNil(sent.user)
        XCTAssertNil(sent.serverName)
        XCTAssertNil(sent.breadcrumbs)
        XCTAssertNil(sent.context?["culture"])
        XCTAssertEqual(sent.context?["device"]?.keys.sorted(), ["model"])
        XCTAssertEqual(sent.context?["app"]?.keys.sorted(), ["app_version"])
        XCTAssertEqual(sent.message?.formatted, "joined <redacted>")
        XCTAssertEqual(sent.exceptions?.first?.value, "room <redacted> closed")
    }

    func testAFatalKotlinCrashCapturedByHandIsNotSentTwice() {
        let crashed = Event(level: .fatal)
        crashed.tags = [PhoneReports.kotlinCrashedTag: "true"]
        XCTAssertNil(configured().beforeSend?(crashed))

        let error = Event(level: .error)
        error.tags = [PhoneReports.kotlinCrashedTag: "true"]
        XCTAssertNotNil(configured().beforeSend?(error))
    }

    func testTheCrashStackDropsTheTailACauseShares() {
        XCTAssertEqual(KotlinReports.crashStack([[1, 2, 8, 9], [5, 6, 8, 9], [7, 6, 8, 9]]), [1, 2, 8, 9, 5, 6, 7])
        XCTAssertEqual(KotlinReports.crashStack([[1, 2]]), [1, 2])
    }

    func testTheCrashReasonNamesEachCause() {
        let reason = KotlinReports.crashReason([
            (type: "kotlin.RuntimeException", message: "wrapped"),
            (type: "kotlin.IllegalStateException", message: "boom"),
        ])
        XCTAssertEqual(reason, "wrapped\nCaused by: kotlin.IllegalStateException: boom")
    }
}
