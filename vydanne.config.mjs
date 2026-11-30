/**
 * vydanne — the App Store Connect / Google Play half of Vinto's release. It writes the listing
 * and pushes it; `zdymak.config.mjs` makes the media it uploads.
 *
 *   npx vydanne auth                   # what resolved, from where — run this before debugging a 401
 *   npx vydanne bridge                 # zdymak's output -> the folders `fill` reads. Every time.
 *   npx vydanne preflight              # the completeness gate
 *   npx vydanne fill --apply           # push the listing (dry run without --apply)
 *
 * Pinned to vydanne 0.9.0 — the version `.claude/skills/vydanne/SKILL.md` was vendored from.
 *
 * **No credentials here, ever.** This file is committed and vydanne refuses a keyId or issuerId
 * found in it. The signing key lives at `~/.appstoreconnect/private_keys/AuthKey_<id>.p8`, the
 * ids come from `ASC_KEY_ID` / `ASC_ISSUER_ID` or the `.env` cascade, and Play's service account
 * from `PLAY_JSON_KEY_FILE`.
 *
 * All three RESOLVE (checked 2026-09-02, `npm run store:auth`): they come from the account-level
 * `~/.appstoreconnect/config.json` the whole portfolio shares, so nothing here needs per-repo
 * setup. This note used to say Vinto had none of them and was blocked on accounts — that was
 * true when it was written and has not been true since the studio's other four apps shipped.
 *
 * What IS still missing is one thing per store, and neither is in this file:
 *   Apple — the app record exists (id 6803030533, 1.0 PREPARE_FOR_SUBMISSION). Nothing blocks
 *           the listing; `preflight` names what is left.
 *   Play  — there is NO package record. `inspect --store google` answers
 *           "Package not found: app.kupalinka.vinto", and the Publishing API cannot create one:
 *           somebody has to make the app in the Play Console and upload the first signed bundle
 *           by hand, which also needs the upload key (ship-and-operate 2.1).
 */
// REQUIRED RELEASE GATE (owner, 2026-10-03; Vinto since 2026-10-05). `prerelease --store google --apply` is refused
// unless THIS bundle has a passing receipt from the API 24 emulator + platform-API scan: ../gulnya/tools/legacy-gate.mjs,
// `npm run play:legacy`. Vinto 1.1 (656) reached the closed track with a java.time `Instant.now()` that ends the app on
// Android 7 the first time a crash report is written (a lost socket is enough), and nothing could see it; Niva 1.1 and
// Vodar 1.1 launch-crashed on every Android 7 phone the same way. Fails CLOSED: with ../gulnya absent the upload is
// refused, not skipped. The only valve is LEGACY_GATE_WAIVER="<reason>" (logged).
{
  const gate = await import("../gulnya/tools/legacy-gate.mjs").catch(() => null);
  const uploading = process.argv.includes("prerelease") && process.argv.includes("google") &&
    (process.argv.includes("--apply") || process.env.VYDANNE_COMMIT === "1");
  // journey: the receipt must also show smoke.journey.mjs played on this bundle (open on a fresh install, one solo round
  // per tier; owner, 2026-10-07; Vinto since gulnya/perf-regression-and-field-metrics S-53).
  if (gate) gate.guardRelease({ aab: "./dist", journey: true });
  else if (uploading) {
    console.error("legacy gate: ../gulnya is not checked out, so the API 24 gate cannot run — refusing to upload.");
    process.exit(1);
  }
}

// REQUIRED RELEASE GATE (owner, 2026-10-07; Vinto since gulnya/perf-regression-and-field-metrics S-53). `prerelease
// --apply` to the App Store is refused unless this checkout has a passing release smoke test on an iPhone and an iPad
// (open on a fresh install, idle, open the share sheet once, one solo round per tier with a trip to the background,
// read how it ended): ../gulnya/tools/ios-smoke.mjs, `npm run ios:smoke`, and the .ipa carries the build number it
// passed on. Niva 1.5 crashed on every iPad at Share because nothing had ever tapped it there. Fails CLOSED: with
// ../gulnya absent the upload is refused, not skipped. The only valve is IOS_SMOKE_WAIVER="<reason>" (logged).
{
  const smoke = await import("../gulnya/tools/ios-smoke.mjs").catch(() => null);
  const si = process.argv.indexOf("--store");
  const uploading = process.argv.includes("prerelease") && (si < 0 || process.argv[si + 1] === "apple") &&
    (process.argv.includes("--apply") || process.env.VYDANNE_COMMIT === "1");
  if (smoke) smoke.guardRelease({ ipa: "./dist" });
  else if (uploading) {
    console.error("ios smoke: ../gulnya is not checked out, so the release smoke test cannot be checked — refusing to upload.");
    process.exit(1);
  }
}

// REQUIRED RELEASE GATE (owner, 2026-11-18, 2026-11-30; gulnya/perf-regression-and-field-metrics AC-6, AC-7, AC-11,
// D-10). `prerelease --apply` (the App Store, or Play with --store google) is refused unless dist/perf-compare.json
// holds a passing lab comparison of THIS file with the store build kept in ~/.portfolio/releases/vinto. The comparison
// is its own command, run during a release and never chained into an upload script: once the release's file is built
// and through its smoke or legacy gate, run `npm run perf:android` or `npm run perf:ios` (or the per-device ones,
// perf:android:pixel_2gb, perf:android:pixel7, perf:ios:low, perf:ios:phone: one heavy job per lab device, each playing
// the store build and then the candidate on the same journey) on that file, and then upload that same file. The gate
// knows the file by its sha256, so a file built after the comparison is refused. On CI, a runner with no lab, the gate
// prints that no comparison was run and passes; a comparison there that failed still refuses. A first release, with no
// kept build, passes and says so (E-1). Fails CLOSED: with ../gulnya absent the upload is refused, not skipped.
{
  const perf = await import("../gulnya/tools/perf-compare.mjs").catch(() => null);
  const uploading = process.argv.includes("prerelease") &&
    (process.argv.includes("--apply") || process.env.VYDANNE_COMMIT === "1");
  if (perf) perf.guardRelease({ ipa: "./dist", aab: "./dist" });
  else if (uploading) {
    console.error("perf compare: ../gulnya is not checked out, so the lab comparison cannot be checked — refusing to upload.");
    process.exit(1);
  }
}

// KEEPS THE STORE BUILD (gulnya/perf-regression-and-field-metrics AC-5). Once `prerelease --apply` succeeds, the file
// it uploaded is kept in ~/.portfolio/releases/vinto/<version>-<build>/ by ../gulnya/tools/release-keep.mjs (the
// `middleware` below), the store build the next release's lab comparison plays against.
const keep = await import("../gulnya/tools/release-keep.mjs").catch(() => null);

// REQUIRED RELEASE GATE (owner, 2026-10-04). Every store upload is refused while the text it ships has a voice ERROR:
// `prerelease` checks the in-app strings and release notes, `fill`/`push`/`prepare` the listing. The rules and why:
// ../gulnya/claude/skills/portfolio-voice. Fails CLOSED: with ../gulnya absent the upload is refused, not skipped.
// The only valve is VOICE_GATE_WAIVER="<reason>" (logged). CI asserts this block is here.
{
  const voice = await import("../gulnya/tools/voice/gate.mjs").catch(() => null);
  if (voice) voice.guardRelease();
  else if (process.argv.includes("--apply") || process.env.VYDANNE_COMMIT === "1") {
    console.error("voice gate: ../gulnya is not checked out, so the text cannot be checked — refusing to upload.");
    process.exit(1);
  }
}

export default {
  // Both stores, one identifier: `androidApp/build.gradle.kts` sets `applicationId` and
  // `iosApp.xcodeproj` sets `PRODUCT_BUNDLE_IDENTIFIER` to this same string.
  bundleId: 'app.kupalinka.vinto',

  // The fallback for every locale without its own listing, so it must be populated. British
  // rather than American because that is the English the app is written in.
  primaryLocale: 'en-GB',

  // iOS only. The Compose desktop target exists to look at a UI change quickly (ARCHITECTURE §8),
  // not to ship — so there is no Mac App Store listing to keep in step. Android is the separate
  // `google` block below, not a platform here.
  platforms: ['IOS'],

  /**
   * Only what is actually translated. `composeApp/.../composeResources/` has `values/` and
   * `values-ru/` and nothing else, and a listing in a language the app does not speak sends
   * people to a screen they cannot read.
   *
   * Two things to know before this list grows to match `Language.kt`'s twenty:
   *
   * * **Belarusian has no App Store language.** `be` is in `Language.kt` and Apple has no
   *   listing locale for it, so it can never appear here — vydanne flags it rather than failing
   *   an upload halfway. Google Play does have `be`, so it can go in `google` when translated.
   * * Apple's codes are not the resource folder names. vydanne maps `ru` -> `ru`, `de` -> `de-DE`
   *   and so on; `localeMap` below is only for disagreements, and there are none yet.
   */
  // Every language the APP ships in, so the listing can be read by the same people the app can.
  // It said ['en', 'ru'] while `values-*` held twenty: a German player got a German game behind an
  // English store page, which is the half of localisation nobody sees until they are the one
  // reading it. `vydanne locales` maps these to each store's own codes — Apple and Play disagree,
  // and Play is the one with the surprises (`zh-CN`, `iw-IL`, `in-ID`).
  uiLocales: [
    'en', 'id', 'de', 'es', 'es-MX', 'fr', 'it', 'pl', 'pt', 'tr',
    'be', 'ru', 'uk', 'he', 'ar', 'ur', 'hi', 'bn', 'ko', 'ja', 'zh',
  ],

  /**
   * `versionCode` / `CFBundleVersion` = `git rev-list --count HEAD` + 100.
   *
   * Not a preference — a repair. The release work that produced builds 384, 402 and 423 was
   * archived from the long pre-squash branch and then cherry-picked onto master, so master's
   * count fell to 386: BELOW three numbers already spent. Google Play reserves every versionCode
   * it has ever been given and refuses one that does not strictly exceed the last, so there was
   * no way back down. `Scripts/build-number.sh` adds the same 100, and so does
   * `androidApp/build.gradle.kts`.
   *
   * Without this line `releases` reports every build as "past HEAD — built elsewhere", which is
   * how the offset was found to have cost the commit mapping. `tools/check-release-branch.mjs`
   * is what stops it happening a second time.
   */
  buildNumberOffset: 100,

  metadataDir: 'fastlane/metadata',

  /**
   * One product, and it is not a cosmetic.
   *
   * `docs/design/MONETIZATION.md` sequences the cosmetics — decks, backs, felts — after store
   * releases exist, and its rule is that the shop ships with its first premium deck rather than
   * empty. The supporter pack is the exception, and deliberately: it is not a shop, it is a way
   * to say thanks, and it needs nothing built to be honest because **it unlocks nothing**.
   *
   * `productId` matches `SUPPORT_PRODUCT` in `composeApp/.../Support.kt` exactly, and the same
   * id must be created in the Play Console. One constant is asked of both stores; a mismatch is
   * a store answering "no such product" and a button reporting unavailable, which looks exactly
   * like a network problem and is not one.
   *
   * **Consumable**, so it can be given more than once — which is only honest because nothing is
   * unlocked. A non-consumable would be a receipt for a thing that does not exist.
   *
   * The `price` here is what vydanne declares; the figure a player sees is the store's own
   * localisation of it, which is why neither client formats a price itself.
   */
  iaps: [
    {
      productId: 'vinto.support.five',
      type: 'consumable',
      price: 4.99,
      // <= 30 chars, App Store facing — and the same words as the panel it sits in
      // (`settings_support`), so a reviewer holding the screenshot is reading one name, not two.
      displayName: 'Support the game',
      // <= 45 chars, and it has to do two jobs in one line: say what the thing IS, and say what it
      // does not do. "A thank you. Unlocks nothing." only did the second — it named no recipient,
      // so the obvious question ("a thank you to whom, for what?") was the one it left open. The
      // paywall answer stays, because a support button in a game usually means one somewhere and
      // that is the reviewer's first question too.
      description: 'A tip for the developer. Nothing is locked.',
      reviewNote:
        'A tip jar. Consumable, repeatable, and grants no content, feature or advantage — ' +
        'the game is free and has nothing locked. No account is needed; the reviewer can ' +
        'reach it from Settings, first screen, and test it through the StoreKit sandbox.',
      // The word "donation" is deliberately absent from every field above. Apple's 3.2.2 reserves
      // it for registered nonprofits; a tip to the developer of a free app is the ordinary shape,
      // and the only thing that turns one into the other is the label. MONETIZATION.md carries it.
    },
  ],

  // **vydanne does not create these.** It has no `inAppPurchases` call — `vydanne iap`
  // (`npm run store:iap`) validates the two length limits and prints the fields, and a person
  // types them into both consoles. MONETIZATION.md has the field-by-field runbook.
  //
  // The one field that is not typed is Apple's REQUIRED review screenshot, and it is made the way
  // every other store image here is: the app renders the capture (`IapShotTest`), zdymak composes
  // the file a store will accept (the `iap` device group in `zdymak.config.mjs` — no alpha, which
  // ASC rejects), and `npm run capture-iap` is both. The upload is
  // `store-assets/iap-review/01-support-review.png`, and there is deliberately NO PRICE in it:
  // a figure is right for one storefront and wrong for the rest, and it goes stale when a tier
  // moves. Play asks for no screenshot at all.

  /**
   * 4+, and every content question below is genuinely NONE.
   *
   * It was briefly not. For one pass this app declared `userGeneratedContent: true`, because
   * online play took a typed nickname and a public room posted it to `/rooms` where strangers
   * read it — text one player authors and others see, which is what Guideline 1.2 is about. The
   * declaration was correct and the rating went up with it.
   *
   * **The feature changed rather than the answer.** Names are now minted from a fixed vocabulary
   * (`shared/protocol`'s `Nickname.kt`): there is no text field anywhere in the app, and the room
   * refuses any name its own vocabulary could not have produced — so the guarantee holds for the
   * SERVICE and not merely for this build, which matters because a modified client can send
   * anything. Nobody authors anything, so there is nothing to filter, report or block, and `false`
   * is a true statement again.
   *
   * If a text field ever comes back, this is the field that has to change with it, and the 1.2
   * obligations come back at the same time.
   */
  rating: '4+',

  // The two app-level facts that block **Add for Review** and that nothing else in vydanne sets.
  // `npm run store:appinfo` once per app; re-running is a no-op.
  categories: {
    primary: 'GAMES',
    primarySubcategoryOne: 'GAMES_CARD', // it is a card game before it is anything else
    primarySubcategoryTwo: 'GAMES_STRATEGY', // deduction and a called bluff, not a dexterity game
  },

  // "Does the app contain, show or access third-party content?"
  //
  // **Answerable now, and it was the one field blocking submission.**
  //
  // It used to be unset, with a long note explaining why: the four seat portraits were
  // anthropomorphic ninja turtles named Leonardo, Raphael, Michelangelo and Donatello, nicknamed
  // Leo, Raph, Mikey and Don, and those names reached `BOT_NAMES`, `initializeGame`,
  // `SeatPlate.portraitFor` and the tutorial string `beat_seats_title`. One background read
  // "SHELL SHOCK". That is the Teenage Mutant Ninja Turtles cast however it was arrived at, App
  // Store Review 5.2 and Play's IP policy both refuse it, and screenshots of the table would have
  // published it.
  //
  // What replaced them is original and generated in this repository: the four classical elements,
  // each drawn as three engraved lines — fire standing up and wavering, water lying down and
  // rolling, earth dead straight, air curling away — from the deck's own palette, with the seats
  // named Ember, Tide, Dune and Gale to match. The elements are nobody's property; the drawings
  // are this repository's own, and deliberately not a copy of any particular depiction of them.
  // Masters in `brand/avatars/`, converted to vector drawables by
  // `tools/svg-to-drawable.mjs`, and `brand/avatars/_shared.md` records the whole reasoning.
  // Nothing in the build is anybody else's any more, so `false` is now a true statement rather
  // than a convenient one.
  //
  // The one piece of third-party *anything* left is the name Vinto! itself, which is somebody
  // else's game — and that is a licensing question about the app's subject, not third-party
  // content shipped inside it. Every client says so on its first screen and links to
  // <https://vinto.game>, which is what `AttributionTest` holds.
  contentRights: false,

  // No sign-in wall anywhere — online play asks for a nickname, not an account — so App Review
  // needs no demo account. If that ever changes the credentials go in
  // fastlane/metadata/review_information/{demo_user,demo_password}.txt, which .gitignore excludes
  // because that whole directory is PII.
  reviewContact: { demoAccountRequired: false },

  /**
   * What actually leaves the device. Wider than the rest of the portfolio's apps, and the reason
   * is online play: Niva, Vodar and Palon have no server to talk to, and Vinto has a room.
   *
   *   PRODUCT_INTERACTION  anonymous counts. `AnalyticsPrivacyTest` walks the sealed event
   *                        hierarchy by reflection and fails on any field that is not a number,
   *                        a boolean or an enum — so a room code, a nickname or a token has
   *                        nowhere to sit. Opt-OUT, in Settings, and `consentChanged` discards
   *                        what was buffered rather than flushing it.
   *   CRASH_DATA           Sentry. `CrashReportTest` pins what rides along: the deal's gameId,
   *                        the round and the turn. No identifier.
   *   PERFORMANCE_DATA     the same pipe.
   *   USER_ID              the guest id (`Identity.mintGuestId` — `guest-` + 32 hex digits),
   *                        which persists in the vault and goes to the room as `ownerId`. It is
   *                        minted on the device and tied to nothing, but it IS a persistent
   *                        pseudonymous identifier and declaring otherwise would be false.
   *   OTHER_USER_CONTENT   the nickname. Free text, 1–16 characters after `cleanNickname`, shown
   *                        to everyone in the room and — for a public room — to strangers in the
   *                        `/rooms` list.
   *
   * `tracking: false` is exact: nothing here is joined to data from other companies' apps or
   * sites, and there is no advertising identifier anywhere in the build.
   *
   * All five are collected only for the feature that needs them, and none is linked to a person,
   * because there is no person to link to — there are no accounts.
   */
  privacy: {
    collected: ['PRODUCT_INTERACTION', 'CRASH_DATA', 'PERFORMANCE_DATA', 'USER_ID', 'OTHER_USER_CONTENT'],
    tracking: false,
  },

  /**
   * Accessibility Nutrition Labels. These are CLAIMS made to Apple, and Apple's bar for each is
   * that a person can do the app's common tasks with the feature on: start a game against the
   * bots, take turns (draw; swap or discard; use a card's power; call Vinto), reach the round's
   * score sheet, and open the help, the settings and the online lobby.
   *
   * The evidence is the iOS UI tests in iosApp/iosAppUITests (target iosAppUITests, scheme
   * iosApp), run on the real build on an iPhone 18 Pro Max simulator, iOS 27, 2026-10-06 04:44-05:23.
   * XCUITest reads the same accessibility tree VoiceOver and Voice Control read. It cannot run
   * VoiceOver itself, so VoiceOver's gestures and its speech are not tested, and neither is iPad.
   *
   * RE-RUN (r4, 2026-10-06, on a fresh build): all five passed, with the JVM subset and detekt.
   * Three failures of r3 were fixed first: Settings' Back on the Game page went home instead of to
   * the settings (App.kt); the round at the largest text and the score-sheet audit looked for "Deal
   * the next round", which at 2.35x is below the fold and out of the tree until scrolled to (the
   * tests now scroll to it, as a person would); and the back chevron was a clipped sliver at 2.35x
   * (Tiles.kt). Passed: CommonTaskTests settings + largest-text round, AccessibilityAuditTests score
   * + settings + lobby.
   *
   *   voiceover        TRUE. CommonTaskTests.testARoundAgainstTheBotsThroughTheAccessibilityTree
   *                    passed: a whole round, every control found by its accessibility label and
   *                    pressed through XCUI, never a coordinate (New game, both setup peeks, a
   *                    card's power and its target, a swap, Call Vinto, the score sheet). It reads
   *                    back that a card turned over says its face ("You, card 1, K, worth 0"),
   *                    which it did not before 2026-10-05: the peek, the game itself, was drawn
   *                    and never spoken. AccessibilityAuditTests, Apple's performAccessibilityAudit
   *                    on ten screens x light/dark x default/2.35x: nine passed, and the tenth
   *                    (score sheet) found nothing either and failed on the test's own marker.
   *                    The help sheet and the lobby are walked by name (CommonTaskTests, passed).
   *                    Open and off the common task, held as expected failures where found: every
   *                    face and colour in the lobby's face picker is an unnamed button
   *                    (IdentityControl.kt AvatarPicker, needs new strings); a seat plate half
   *                    under the lesson's coach has no name (SeatPlate.kt).
   *   voiceControl     TRUE. VoiceControlTests.testEveryControlOnEveryMainScreenHasASayableName
   *                    passed: every enabled control on ten screens has a name with no glyph,
   *                    emoji or doubled word, and no two controls share one (the sheet's ✕ and the
   *                    dark behind it are both Close, and both close it). The rounds above are
   *                    played by those names. Open and off the common task, expected failures
   *                    there: the lesson's coach panel is one button named by all fourteen chapter
   *                    dots (TeachScreen.kt), and three of the coalition plan's controls say their
   *                    name twice, "Plan, PLAN" (TableScreen.kt PlanSwitch, PlanFelt.kt Word).
   *   largerText       TRUE (r4 passed). LargerTextTests.testTextGrowsToAtLeastTwice-
   *                    ItsSizeThroughDynamicType passed: measured on the glyphs, 1.94x at AX-L and
   *                    2.35x at the largest size (DynamicType.kt; Compose's own scale stopped at
   *                    1.8x). At 2.35x the round got through peeks, a power, a swap and Call Vinto
   *                    to the score sheet, whose buttons are a scroll below the fold; About, last
   *                    in the settings, is one scroll away (testAtTheLargestTextTheLastSettingIs-
   *                    ReachedByScrolling, passed). The 2.35x screenshots of all ten screens show
   *                    no word cut off without a scroll to bring it in: Home, the settings, the
   *                    lesson's coach (TeachScreen.kt) and the plan's word rows (PlanFelt.kt)
   *                    scroll. Still open at 2.35x and off the common task: claim badges on the
   *                    coalition plan are wider than the cards they sit on and overlap them
   *                    (audit-plan-*-AX-XXXL.png), as LargeTextTest also lists.
   *   sufficientContrast  TRUE. AccessibilityAuditTests: Apple's contrast check, sampled from the
   *                    rendered pixels, found nothing on any of ten screens in either palette at
   *                    either size, the help sheet's Badges tab (the seat marks fixed on
   *                    2026-10-05) included. On the JVM, ContrastTest, ScreenContrastTest and
   *                    LegendMarksContrastTest hold the WCAG ratios through the theme.
   *   darkInterface    TRUE. The app follows the system appearance (Settings > Theme > System is
   *                    the default); AccessibilityAuditTests sets the simulator dark with
   *                    XCUIDevice.appearance and audits all ten screens in it.
   *   differentiateWithoutColorAlone  TRUE. Every card face carries its rank in large print and
   *                    says it; seat states are marks (bot, crown, coalition) with spoken names; the
   *                    score sheet names the caller and the best hand in words; a card that can be
   *                    touched pulses where a chosen one holds still. Checked by eye on the audit
   *                    screenshots turned to greyscale, where every one of those still reads.
   *   reducedMotion    TRUE. ReducedMotionTests.testTheWaitingSeatHoldsStillUnderReduceMotion,
   *                    run twice with the simulator's own setting: Reduce Motion off, the waiting
   *                    seat changed 4735 pixels in 0.45 s; on, 0. That is the iOS setting through
   *                    Motion.ios.kt and LocalReducedMotion to the drawing. The card flip, Home's
   *                    fan, the name re-roll's spin and the opening card's bounce ignored it until
   *                    2026-10-05 (CardTurnTest holds the flip).
   *   captions / audioDescriptions  FALSE: there is sound but no speech and no video.
   *
   * The fixes behind these labels are in the working tree on 2026-10-06; the labels describe the
   * build that carries them, not 1.2 (665).
   */
  accessibility: {
    voiceover: true,
    voiceControl: true,
    largerText: true,
    sufficientContrast: true,
    darkInterface: true,
    differentiateWithoutColorAlone: true,
    reducedMotion: true,
    captions: false,
    audioDescriptions: false,
  },

  /**
   * EXEMPT, not "standard" — so there is no `algorithms`/`statement` to write and
   * `npm run store:compliance` prints "nothing to self-classify" and files nothing with BIS.
   *
   * Vinto implements no cryptography of its own. Everything that leaves the device goes over
   * plain HTTPS/WSS — the room socket, the two beacons, Sentry — which is encryption supplied by
   * the operating system's TLS stack and exempt under the EAR. Do NOT copy asilak's "standard"
   * here: that app ships its own end-to-end encryption, which is the only reason it needs the
   * self-classification report. The team id is the studio's, the same one Palon files under.
   */
  export: { encryption: 'exempt', appName: 'Vinto', version: '1.2', teamId: 'JNHFD8PCM8' },

  // The signed .ipa for `npm run store:prerelease`; a directory takes its newest, matching how
  // google.aab works. The build number comes from the archive's own CFBundleVersion, so
  // re-uploading one Apple already holds fails loudly instead of silently.
  ios: { ipa: './dist' },

  // App Preview videos, from zdymak's `appstore-preview` target. Apple wants 15–30s and no bezel;
  // `zdymak.config.mjs` is set up to produce exactly that.
  previews: [
    {
      platform: 'IOS',
      type: 'IPHONE_67', // 6.9"
      // zdymak's own output, read where it writes it. Copying the file into another folder by
      // hand is the step that goes stale the first time somebody re-renders and forgets.
      file: 'store-assets/appstore-preview.mp4',
      poster: '00:00:03:00',
      locales: ['en-GB'],
    },
  ],

  /**
   * What `bridge` carries from zdymak's output beyond the ordinary sets.
   *
   * The iPhone Duo set is ten pictures between the closed screen and the open one, and the folders
   * are named so the set cannot quietly change: zdymak also knows the open screen upright and the
   * closed one on its side, and rendering either would push the set past ten. Six closed, four open
   * on its side (`zdymak.config.mjs`, `DUO_OPEN`), the closed six first.
   *
   * The header strip and the search picture (iOS 27) need nothing here: zdymak's `appstore-header`
   * and `appstore-search` land in `fastlane/creative/<locale>/` by their own names, and
   * `vydanne creative` places them through the App Asset Library.
   */
  bridge: {
    // The Duo's ten, folder by folder in this order (zdymak.config.mjs, `duo`): closed, then open.
    apple: {
      iphoneduo: {
        dirs: [
          'appstore-iphone-duo-outer',
          'appstore-iphone-duo-outer-landscape',
          'appstore-iphone-duo-inner-landscape',
          'appstore-iphone-duo-inner',
        ],
      },
    },
    // Play's phone slot takes the CAPTIONED set (owner, 2026-10-22: "android lacks captions on
    // screenshots"). Without this the bridge prefers a `play-phone-plain/` whenever one is on disk,
    // and an old one left in store-assets would still be uploaded bare. Google's guidance allows a
    // tagline on a phone shot; why, and why the tablet stays bare, is in zdymak.config.mjs (`android`,
    // `androidTablet`). The tablet slot keeps the bridge's default, `play-tablet-plain/`.
    play: { phoneScreenshots: 'play-phone' },
  },

  // Google Play. Package-scoped: vydanne only ever touches this packageName.
  google: {
    packageName: 'app.kupalinka.vinto',


    /**
     * A draft app can only be given draft releases.
     *
     * This app has never been published, and Play refuses a `completed` release on any track but
     * internal while that is true — "Only releases with status draft may be created on draft
     * app.", which names neither the track nor the fix. So the release lands in Play Console and
     * waits for a human to start the rollout, which is where an unpublished app's first one
     * belongs. Drop this line the day the app is live and rollouts should begin on upload.
     */
    // 'completed' rolls the build out to the track's testers as the track's one release. It was
    // 'draft' while the app had never been published anywhere, which Play insists on; a draft
    // beside a live release is what that setting produces once a track is live, and it is not
    // what "a build for the testers" means.
    releaseStatus: 'completed',
    metadataDir: 'fastlane/metadata/android',
    defaultLocale: 'en-GB',
    // The signed bundle `prerelease` uploads. A DIRECTORY, so it takes the newest build in it and
    // there is no path to update on every release — the same shape as `ios.ipa` above.
    //
    // `dist/`, as in every game, and no longer Gradle's own output folder: `npm run play:build`
    // builds `:androidApp:bundleRelease` with the version stamped from git (`androidApp`, not
    // `composeApp`, because since AGP 9 the application half lives in its own module) and copies
    // that one bundle to `dist/vinto-<version>-<code>.aab`. `npm run play:legacy` then writes its
    // receipt beside it, and the guard at the top of this file names the same folder, so the gate
    // and the upload resolve the same newest bundle. Gradle's folder held thirty old builds.
    //
    // See VERSIONING.md — Play refuses an upload whose versionCode does not strictly exceed the
    // last one on the track, and the commit count is what guarantees that.
    aab: './dist',

    // THE CLOSED TRACK, always — `alpha` is Play's API name for it and the Console calls it
    // "Closed testing". This line said `internal` while its comment claimed to be closed, and the
    // two are different audiences: internal testing is capped at 100 addresses on a list and
    // bypasses review, which makes it the track for checking that an upload works at all. Closed
    // testing is where a build meets people who are going to play it, and it is the one this
    // project ships to.
    //
    // `production` is a refusal in vydanne rather than a flag, and that is the right shape:
    // shipping to the public is a person pressing a button. Every store-mutating command is a dry
    // run until `--apply`, so a mistake here costs a diff and not a release.
    track: 'alpha',
  },

  /**
   * WHAT USED TO BE UNANSWERED HERE, and how each was answered. Both blocked submission; neither
   * does now, and both were closed by changing the app rather than by choosing a kinder answer.
   *
   * **1. `contentRights`.** The seat portraits were derivative of somebody else's characters. They
   * are original and generated now (`brand/avatars/_shared.md`), so the field is `false` and true.
   * The media pipeline is unblocked with it: `zdymak` was barred from running at all, because it
   * would have baked the old art into every screenshot and into the App Preview.
   *
   * **2. `ageRating`, and the user-generated content behind it.** Online play used to take a typed
   * nickname, and a public room posted it to `/rooms` where strangers read it. That is UGC, it
   * obliges an app to ship filtering, reporting and blocking under Guideline 1.2, and it takes the
   * rating off 4+.
   *
   * Three ways out were put to the product owner: build the moderation, hide the public list, or
   * stop taking typed text at all. **The third was chosen**, and it is the only one that removes
   * the category instead of managing it — hiding the public list would have shrunk the audience
   * for a typed name without changing what it is. Names are minted from a shared vocabulary now,
   * and the room refuses anything else, so the claim holds for the service rather than for the
   * build.
   *
   * What is left is ordinary and named by `preflight`: the review contact (PII, so it lives in the
   * gitignored `fastlane/metadata/review_information/`) and the screenshots.
   */

  // The KEEPS THE STORE BUILD block at the top: each successful `prerelease --apply` keeps the file it uploaded.
  middleware: [...(keep ? [keep.releaseKeep({ app: 'vinto' })] : [])],
};
