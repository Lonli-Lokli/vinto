import XCTest

/// One solo round against the three bots, played to its verdict through the accessibility tree, for the release smoke
/// (`ReleaseSmokeTests`). No capture handle: the store build has none, so the round is dealt from Home as a player's.
///
/// The policy is the shortest round, with the same choices every run, so two builds' runs meet the same screens:
/// answer the setup peeks, draw and discard (never swap, never use a power, never toss in), and call Vinto at the
/// first chance after the mid-board marks. The bots decide as much as the journey, so a round ends won or lost as it
/// falls (`smoke.marks.json`'s note); calling first with an unseen hand mostly loses. The answers to the table's other
/// questions are `CommonTaskTests`' (a bot's call, the coalition's plan, a King's rank).
///
/// The end is read from the felt's verdict, "You won this round" or "You lost this round" where we called and "The
/// coalition won this round" or "The coalition lost this round" where a bot did, and only once it still stands a few
/// seconds later, never from a score or a waiting line, which change before a round ends (Vodar's lab faults,
/// gulnya/perf-regression-and-field-metrics S-27-split).
@MainActor
enum SoloRound {
    enum Verdict: String {
        case won, lost
    }

    /// The felt's verdict lines: the caller's (`table_round_you_won`, `table_round_you_lost`) and a coalition
    /// member's (`table_round_coalition_won`, `table_round_coalition_lost`). Where a bot called we are in the
    /// coalition, so its result is ours: the coalition winning is our round won.
    static let wonLines = ["You won this round", "The coalition won this round"]
    static let lostLines = ["You lost this round", "The coalition lost this round"]

    /// A round at the brisk pace takes about a minute (`CommonTaskTests`); five gives a busy shared Mac room and still
    /// stops a table that offers nothing well inside a test's allowance.
    static let limit: TimeInterval = 5 * 60

    /// How long the verdict must stand before it counts.
    static let settle: TimeInterval = 3

    /// The questions answered by touching a card, as the table asks them (`CommonTaskTests.touchACard`).
    private static let touchACard = [
        "Look at two of your cards", "One more card to look at", "Which card does it replace?",
        "Look at one of your own cards", "Look at one card of another player", "Choose any card",
        "Choose two cards, from two different players", "Look at two cards, from two different players",
        "Who draws a card?"
    ]

    /// Plays the table in [app] to its verdict and returns it, or nil (a failure is recorded) when none came within
    /// [limit]. [onOwnTurn] runs once, the first time the human seat is asked to play (Draw Card or Call Vinto on
    /// offer), before anything is pressed: the mid-board marks.
    static func play(
        _ app: XCUIApplication, by test: XCTestCase, name: String, onOwnTurn: () -> Void
    ) -> Verdict? {
        var log: [String] = []
        defer { Harness.write(log.joined(separator: "\n"), name: "\(name).log") }
        var tookTurn = false
        var called = false
        var step = 0
        let end = Date().addingTimeInterval(limit)
        while Date() < end {
            step += 1
            let nodes = Harness.snapshot(app)
            let labels = nodes.map(\.label)
            if let seen = verdict(in: labels) {
                RunLoop.current.run(until: Date().addingTimeInterval(settle))
                if verdict(in: Harness.snapshot(app).map(\.label)) == seen {
                    log.append("\(step): the round ended, \(seen.rawValue)")
                    return seen
                }
                log.append("\(step): \(seen.rawValue) did not stand \(Int(settle)) s")
                continue
            }
            let buttons = nodes.filter { $0.type == .button && $0.enabled && !$0.label.isEmpty }.map(\.label)
            let has = { (label: String) in buttons.contains { $0.caseInsensitiveCompare(label) == .orderedSame } }
            if !tookTurn, has("Draw Card") || has("Call Vinto") {
                tookTurn = true
                log.append("\(step): our first turn")
                onOwnTurn()
                continue
            }
            if !called, tookTurn, has("Call Vinto") {
                called = true
                press(app, "Call Vinto", &log, step)
                continue
            }
            if let label = answer(labels: labels, buttons: buttons, has: has) {
                press(app, label, &log, step)
            } else {
                Thread.sleep(forTimeInterval: 0.5) // the bots are playing
            }
        }
        Harness.record(app, name: "\(name)-no-verdict", into: test)
        XCTFail("\(name): no verdict within \(Int(limit)) s; the tree is kept as \(name)-no-verdict")
        return nil
    }

    /// The verdict [labels] show, if any.
    static func verdict(in labels: [String]) -> Verdict? {
        let won = labels.contains { wonLines.contains($0) }
        let lost = labels.contains { lostLines.contains($0) }
        if won == lost { return nil }
        return won ? .won : .lost
    }

    /// What the policy presses for the question on the table, or nil while there is nothing to answer.
    private static func answer(labels: [String], buttons: [String], has: (String) -> Bool) -> String? {
        let asked = { (prompt: String) in labels.contains { $0.localizedCaseInsensitiveContains(prompt) } }
        for start in ["Start the round", "I’m ready"] where has(start) { return start }
        // Only these questions are answered by a card: in a toss-in window our cards are buttons too, and touching one
        // there is a throw that costs a penalty if it is wrong.
        if touchACard.contains(where: asked) {
            let cards = buttons.filter { $0.contains(", card ") }
            let own = cards.filter { $0.hasPrefix("You, card ") && !$0.contains("worth") }
            if let card = own.first ?? cards.first { return card }
        }
        if has("Swap Cards"), has("Discard") { return "Discard" }
        if asked("Say what it is"), has("Put it down") { return "Put it down" }
        let others = [
            "Leave them", "Done", "Continue", "Share what I know", "That’s all I know", "Agree", "Start the turns",
            "Draw Card"
        ]
        return others.first(where: has)
    }

    private static func press(_ app: XCUIApplication, _ label: String, _ log: inout [String], _ step: Int) {
        let button = Harness.button(app, label)
        guard button.waitForExistence(timeout: 5) else {
            log.append("\(step): \(label) went away before it could be pressed")
            return
        }
        guard button.isHittable else {
            log.append("\(step): \(label) is not hittable at \(button.frame)")
            return
        }
        button.tap()
        log.append("\(step): pressed \(label)")
    }
}
