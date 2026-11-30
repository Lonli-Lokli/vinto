import ComposeApp
import Foundation
import Sentry

/// A Kotlin throwable as the crash handler reads one: the name, the reason and the stack (D4).
final class KotlinException: NSException, @unchecked Sendable {
    private let addresses: [NSNumber]

    init(_ report: BridgedReport) {
        let chain: [BridgedThrowable] = report.chain
        let stack: [UInt] = KotlinReports.crashStack(chain.map { throwable in
            throwable.frames.map { UInt(bitPattern: Int($0.address)) }
        })
        addresses = stack.map { NSNumber(value: $0) }
        let reason: String = KotlinReports.crashReason(chain.map { (type: $0.type, message: $0.message) })
        super.init(name: NSExceptionName(chain.first?.type ?? "kotlin.Throwable"), reason: reason, userInfo: nil)
    }

    @available(*, unavailable)
    required init?(coder _: NSCoder) {
        nil
    }

    override var callStackReturnAddresses: [NSNumber] {
        addresses
    }

    deinit {
        // Nothing to release: the process ends with it.
    }
}

/// Kotlin's reports, made into what `sentry-cocoa` sends (design D4): Kotlin hands over plain values
/// (`CrashBridge.kt`), since it cannot see the SDK, and this turns them into Sentry's.
enum KotlinReports {
    /// The one thread a handled report's frames sit on, so the SDK finds their debug images and attaches no stacks of
    /// its own (D4).
    private static let threadId: NSNumber = 0

    /// How long the fallback waits for the transport to store a fatal event before the abort (D4).
    private static let flushTimeout: TimeInterval = 2

    /// Hands Kotlin the closure every report leaves by. Only where the SDK started.
    static func register() {
        CrashBridge.shared.register { report in
            if report.fatal {
                crash(report)
            } else {
                SentrySDK.capture(event: event(report, level: .error, handled: true)) { scope in
                    address(scope, report)
                }
            }
        }
    }

    /// A failure the app survived, as one hand-built event: the exceptions oldest cause first, each with its frames,
    /// and one thread carrying the throwable's, with no debug images of our own (the SDK adds them from the thread).
    static func event(_ report: BridgedReport, level: SentryLevel, handled: Bool) -> Event {
        let event: Event = .init(level: level)
        event.exceptions = report.chain.reversed().map { throwable in
            let exception: Exception = .init(value: throwable.message, type: throwable.type)
            let mechanism: Mechanism = .init(type: "generic")
            mechanism.handled = NSNumber(value: handled)
            exception.mechanism = mechanism
            exception.stacktrace = stacktrace(throwable.frames)
            exception.threadId = threadId
            return exception
        }
        let thread: SentryThread = .init(threadId: threadId)
        thread.current = true
        thread.crashed = NSNumber(value: !handled)
        thread.stacktrace = report.chain.first.map { stacktrace($0.frames) }
        event.threads = [thread]
        return event
    }

    /// Kotlin's frames, oldest first as Sentry wants them, each with its image from `dladdr(3)`. Function, module
    /// and symbol stay empty: symbolication fills them from the dSYM.
    static func stacktrace(_ frames: [BridgedFrame]) -> SentryStacktrace {
        let sentryFrames: [Frame] = frames.reversed().map { bridged in
            let address: UInt = .init(bitPattern: Int(bridged.address))
            let frame: Frame = .init()
            frame.instructionAddress = hex(address)
            var info: Dl_info = .init()
            if let pointer = UnsafeRawPointer(bitPattern: address), dladdr(pointer, &info) != 0 {
                frame.imageAddress = info.dli_fbase.map { hex(UInt(bitPattern: $0)) }
                frame.package = info.dli_fname.map { String(cString: $0) }
            }
            frame.inApp = NSNumber(value: bridged.ours)
            return frame
        }
        return SentryStacktrace(frames: sentryFrames, registers: [:])
    }

    /// The fatal one: the surface and the deal into the live scope, which the crash handler copies at once, then an
    /// `NSException` with Kotlin's stack handed to the SDK's handler, which writes the report for the next launch.
    /// Then return, and Kotlin's runtime aborts as it always did: no `exit`, no flush.
    private static func crash(_ report: BridgedReport) {
        SentrySDK.configureScope { scope in
            address(scope, report)
        }
        if let handler = NSGetUncaughtExceptionHandler() {
            handler(KotlinException(report))
            return
        }
        // No handler, under a debugger: the handled shape at level fatal, stored before the abort, and tagged so a
        // crash the SDK writes after all is dropped (D4).
        SentrySDK.capture(event: event(report, level: .fatal, handled: false)) { scope in
            address(scope, report)
        }
        SentrySDK.flush(timeout: flushTimeout)
        SentrySDK.configureScope { scope in
            scope.setTag(value: "true", key: PhoneReports.kotlinCrashedTag)
        }
    }

    /// Where in a game the app was: the `surface` tag and the `deal` context, as Android's.
    private static func address(_ scope: Scope, _ report: BridgedReport) {
        scope.setTag(value: report.surface, key: "surface")
        var deal: [String: Any] = [:]
        deal["gameId"] = report.gameId
        deal["round"] = report.round?.intValue
        deal["turn"] = report.turn?.intValue
        if !deal.isEmpty {
            scope.setContext(value: deal, key: "deal")
        }
    }

    /// The crash handler's stack: the throwable's frames, then each cause's without the tail it shares with the one
    /// above, as the KMP SDK's `asNSException(appendCausedBy = true)`.
    static func crashStack(_ chains: [[UInt]]) -> [UInt] {
        var stack: [UInt] = []
        var above: [UInt] = []
        for frames in chains {
            var shared: Int = 0
            while shared < frames.count, shared < above.count,
                  frames[frames.count - 1 - shared] == above[above.count - 1 - shared] {
                shared += 1
            }
            stack += frames.dropLast(shared)
            above = frames
        }
        return stack
    }

    /// The message, and a `Caused by:` line per cause.
    static func crashReason(_ chain: [(type: String, message: String)]) -> String {
        chain.dropFirst().reduce(chain.first?.message ?? "") { reason, cause in
            "\(reason)\nCaused by: \(cause.type): \(cause.message)"
        }
    }

    private static func hex(_ address: UInt) -> String {
        String(format: "0x%016llx", UInt64(address))
    }
}
