import XCTest

/// The release smoke test: what a new player does first, on a fresh install of the store build, and what the
/// portfolio's lab compares build against build (gulnya/perf-regression-and-field-metrics D-5). Open the app, idle,
/// open the share sheet once, then play one solo round against the three bots at each tier (the bots' difficulty:
/// Easy, Moderate, Hard), leave each round in the background and come back, and read how it ended.
///
/// REQUIRED before an App Store upload: `npm run ios:smoke` runs it on an iPhone and an iPad, on the iosApp scheme's
/// Release test action (project.yml; `smoke.memory.json` names the configuration), and writes the receipt that
/// `vydanne prerelease --store apple --apply` checks (`../gulnya/tools/ios-smoke.mjs`). The runner uninstalls the app
/// first, so the first method is a first launch with nothing saved. XCTest runs the methods by name, so the numbers
/// keep the launch first and Hard, which switches to the smaller tiers in its own process, last.
///
/// No capture handle: the store build reads none (Harness.swift, CLAUDE.md "The capture build"). Each tier's launch
/// carries only the settings for that launch (`-vinto.settings`, the argument domain over what the app saved: the
/// tier and the brisk pace, which changes how long a bot waits and never what the table offers). A round is played by
/// `SoloRound`'s policy, and ends won or lost as the bots decide.
///
/// **The marks** are D-5's, through gulnya's `SmokeMarks` (ios/ReleaseSmoke; `smoke.marks.json` names the tiers):
/// `launch` and `idle-30s`; per tier `<tier>-playing`, `-paused` and `-resumed` (at the human seat's first turn: Home,
/// 10 s in the background, back in the same process), then `-won` or `-lost` (one of the two, as the round fell); and
/// after Hard's round `hard-then-easy` and `hard-then-moderate` (Easy's and Moderate's tables dealt from Home after
/// the difficulty is chosen in Settings, in Hard's process). `<tier>-shared` is unreachable: a solo round has nothing
/// to share, so the share sheet is checked once from Settings' "Tell somebody", with no mark. A mark that cannot be
/// taken is left out and said in a `SMOKE ... left out:` line, never printed under another name. Every mark's budget
/// and each role's ceiling are in `smoke.memory.json`. Vinto has no music: the marks carry no variant.
@MainActor
final class ReleaseSmokeTests: XCTestCase {
    func test01LaunchAndIdle() {
        executionTimeAllowance = 4 * 60
        continueAfterFailure = false
        // The first launch of a fresh install, with no argument at all.
        let app = XCUIApplication()
        SmokeMarks.launch(app)
        let home = Harness.button(app, "Settings").waitForExistence(timeout: 30)
        XCTAssertTrue(home, "the first launch did not reach Home")
        Harness.record(app, name: "smoke-1-first-launch", into: self)
        RunLoop.current.run(until: Date().addingTimeInterval(30)) // no element query: the app idles
        SmokeMarks.mark("idle-30s")
        print("SMOKE easy-shared, moderate-shared and hard-shared left out: a solo round has nothing to share")

        // The share sheet, once: Settings, About, "Tell somebody".
        Harness.press(app, "Settings")
        let about = Harness.button(app, "About")
        bringOnScreen(about, in: app)
        XCTAssertTrue(about.isHittable, "settings: About cannot be reached")
        about.tap()
        let tell = Harness.button(app, "Tell somebody")
        XCTAssertTrue(tell.waitForExistence(timeout: 10), "About: no Tell somebody")
        bringOnScreen(tell, in: app)
        XCTAssertTrue(tell.isHittable, "About: Tell somebody cannot be reached")
        tell.tap()
        SmokeShareSheet.assertOpens(in: app, by: self)
        SmokeShareSheet.close(in: app, by: self)
        XCTAssertTrue(tell.waitForExistence(timeout: 10), "About did not come back after the share sheet")
        Harness.record(app, name: "smoke-1-back-from-share", into: self)
        app.terminate()
    }

    func test02Easy() { playTier(Self.easy) }
    func test03Moderate() { playTier(Self.moderate) }
    func test04Hard() { playTier(Self.hard, then: [Self.easy, Self.moderate]) }

    /// A tier as the game names it: `Difficulty`'s serial name (the settings' value and the mark's word) and the label
    /// Settings and Home's single-player line show.
    private struct Tier {
        let id: String
        let label: String
    }

    private static let easy = Tier(id: "easy", label: "Easy")
    private static let moderate = Tier(id: "moderate", label: "Moderate")
    private static let hard = Tier(id: "hard", label: "Hard")

    /// [tier]'s round from Home to its verdict, then, for the hardest, each tier in [smaller] dealt in the same
    /// process.
    private func playTier(_ tier: Tier, then smaller: [Tier] = []) {
        // A launch of up to 30 s on the shared simulator, a round of about a minute at the brisk pace (SoloRound.limit
        // at most), marks of 5 s each and the 10 s in the background, and two more deals for Hard: inside XCTest's
        // 600 s ceiling, and a hang stops at SoloRound's limit.
        executionTimeAllowance = 9 * 60
        continueAfterFailure = false
        let id = tier.id
        let app = XCUIApplication()
        let settings = #"{"version":1,"pace":"brisk","difficulty":"\#(id)"}"#
        app.launchArguments = Harness.arguments(state: nil, size: .standard, settings: settings)
        app.launch()
        XCTAssertTrue(app.wait(for: .runningForeground, timeout: 30), "\(tier.label): the app did not come up")
        XCTAssertTrue(soloLine(tier, in: app).waitForExistence(timeout: 30),
                      "\(tier.label): Home does not say \(tier.label); the settings argument did not reach the app")
        deal(in: app)
        Harness.record(app, name: "smoke-2-table-\(id)", into: self)

        let verdict = SoloRound.play(app, by: self, name: "smoke-round-\(id)") { midBoard(app, tier) }
        guard let verdict else { return }
        switch verdict {
        case .won:
            SmokeMarks.mark("\(id)-won")
            print("SMOKE \(id)-lost left out: the round was won")
        case .lost:
            SmokeMarks.mark("\(id)-lost")
            print("SMOKE \(id)-won left out: the round was lost")
        }
        Harness.record(app, name: "smoke-3-\(verdict.rawValue)-\(id)", into: self)

        // D-5's `<hardest>-then-<tier>`: what the hardest table leaves behind under a smaller one. Each ends on its
        // table, which is left once for Home, where the next difficulty is chosen and dealt.
        for next in smaller {
            leaveTable(app)
            choose(next, in: app)
            deal(in: app)
            RunLoop.current.run(until: Date().addingTimeInterval(3)) // the deal settles
            SmokeMarks.mark("\(id)-then-\(next.id)")
        }
        app.terminate()
    }

    /// D-5's `<tier>-playing`, `-paused` and `-resumed`, at the human seat's first turn: the table as it stands, then
    /// Home and 10 s in the background, a mark there, the game brought back in the same process, and a mark on its
    /// table again once the turn is offered again.
    private func midBoard(_ app: XCUIApplication, _ tier: Tier) {
        let id = tier.id
        SmokeMarks.mark("\(id)-playing")
        XCUIDevice.shared.press(.home)
        RunLoop.current.run(until: Date().addingTimeInterval(10))
        SmokeMarks.mark("\(id)-paused")
        app.activate()
        XCTAssertTrue(app.wait(for: .runningForeground, timeout: 15), "\(tier.label): the game did not come back")
        let turn = Harness.button(app, "Draw Card").waitForExistence(timeout: 15)
            || Harness.button(app, "Call Vinto").exists
        XCTAssertTrue(turn, "\(tier.label): the turn was not offered again after the pause")
        RunLoop.current.run(until: Date().addingTimeInterval(2)) // the picture settles
        SmokeMarks.mark("\(id)-resumed")
    }

    /// Home's single-player line, "Single player · three bots · <tier>".
    private func soloLine(_ tier: Tier, in app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(
            format: "label CONTAINS[c] %@ AND label ENDSWITH[c] %@", "three bots", tier.label
        )).firstMatch
    }

    /// From Home to a dealt table: New game when a saved game sits beside it, else Play; the table is up once its first
    /// question is asked.
    private func deal(in app: XCUIApplication) {
        let newGame = Harness.button(app, "New game")
        let play = Harness.button(app, "Play")
        XCTAssertTrue(newGame.waitForExistence(timeout: 15) || play.exists, "Home offers no way to start a game")
        (newGame.exists ? newGame : play).tap()
        let table = Harness.anything(app, containing: "Look at two of your cards").waitForExistence(timeout: 20)
            || Harness.button(app, "Start the round").exists
        XCTAssertTrue(table, "no table was dealt")
    }

    /// From the table back to Home by the header's "Leave the table".
    private func leaveTable(_ app: XCUIApplication) {
        Harness.press(app, "Leave the table")
        let home = Harness.button(app, "Settings").waitForExistence(timeout: 15)
        XCTAssertTrue(home, "leaving the table did not reach Home")
    }

    /// Settings, Game, the Bots row's [tier] chosen, and Back twice to Home, which must then say [tier].
    private func choose(_ tier: Tier, in app: XCUIApplication) {
        Harness.press(app, "Settings")
        Harness.press(app, "Game")
        let segment = app.descendants(matching: .any)
            .matching(NSPredicate(format: "label ==[c] %@", tier.label)).firstMatch
        XCTAssertTrue(segment.waitForExistence(timeout: 10), "settings: no \(tier.label) in the Bots row")
        bringOnScreen(segment, in: app)
        segment.tap()
        Harness.press(app, "Back")
        Harness.press(app, "Back")
        let said = soloLine(tier, in: app).waitForExistence(timeout: 15)
        XCTAssertTrue(said, "Home does not say \(tier.label) after choosing it")
    }

    /// Scrolls [element] into view, when it is not, with drags of a third of the window (shorter than it: a drag the
    /// window's height overshoots a short one), and stops as soon as it can be pressed; never more than twelve.
    private func bringOnScreen(_ element: XCUIElement, in app: XCUIApplication) {
        var drags = 0
        while !(element.exists && element.isHittable), drags < 12 {
            let from = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.7))
            let to = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.37))
            from.press(forDuration: 0.05, thenDragTo: to)
            drags += 1
        }
        // A drag leaves Compose's list flinging, and a tap on a moving list only stops it (S-29: the candidate's
        // About was tapped mid-fling on ios.low and never opened). Wait until the element holds still.
        guard drags > 0 else { return }
        var last = element.frame
        for _ in 0..<15 {
            RunLoop.current.run(until: Date().addingTimeInterval(0.2))
            let now = element.frame
            if now == last { return }
            last = now
        }
    }
}
