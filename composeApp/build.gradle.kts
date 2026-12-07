import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType
import java.util.Properties

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKmpLibrary)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

/**
 * Apple targets only exist on macOS — Kotlin/Native cannot build them elsewhere. Same host
 * check as `shared/shapes`; see that file and `docs/kotlin/README.md` §5.
 */
val isMacOs = System.getProperty("os.name").startsWith("Mac", ignoreCase = true)

if (!isMacOs) {
    logger.warn(
        "composeApp — building WITHOUT the iOS targets on ${System.getProperty("os.name")}. " +
            "Android and web are unaffected; the iosApp Xcode project cannot be built here.",
    )
}

/**
 * Whether Xcode is building the iOS framework for its Capture configuration, the only one that
 * compiles the store screenshots' scenes (CLAUDE.md, "The capture build"). Xcode sets
 * `CONFIGURATION` for the framework build its "Build Kotlin framework" phase runs.
 */
val captureFramework = providers.environmentVariable("CONFIGURATION").orNull == "Capture"

/**
 * Whether this is the web proof's build, the only one whose wasm carries the crash trigger in
 * `src/webProofMain` (vinto/sentry-7817278407-original-failure). Only the exact word `true`
 * turns it on, and no workflow passes it (`TheWebProofNeverShipsTest`).
 */
val webProof = providers.gradleProperty("vinto.webProof").orNull == "true"

kotlin {
    /**
     * `jvmAndroidMain`: code compiled against the Sentry SDK's JVM core, shared by Android, which
     * reports through it, and the JVM, whose suites hold what Android hands it — the options and
     * the scrubber (`PhoneReports.kt`). Android's own half needs a device; this half does not.
     *
     * Extending the template rather than wiring `dependsOn` by hand, which detaches the source sets
     * the template manages (iOS's among them). Android is matched by platform because
     * `withAndroidTarget()` matches only the old `androidTarget()`, not the
     * `com.android.kotlin.multiplatform.library` target this module has.
     */
    @OptIn(ExperimentalKotlinGradlePluginApi::class)
    applyDefaultHierarchyTemplate {
        common {
            group("jvmAndroid") {
                withJvm()
                withCompilations { it.platformType == KotlinPlatformType.androidJvm }
            }
        }
    }

    /**
     * A JVM target that ships nowhere.
     *
     * It exists so the Compose tree can be tested without a device: `runComposeUiTest` renders
     * the real composables headlessly, which catches the failures the presenter tests cannot
     * see — a composition that throws, a screen that draws nothing, a button whose label the
     * player never gets. An emulator would catch those too, on a machine that has one.
     */
    jvm()

    /**
     * The Android half of a library, not of an application.
     *
     * AGP 9 refuses `com.android.library` beside the Kotlin Multiplatform plugin and names
     * `com.android.kotlin.multiplatform.library` as the replacement; it folds the whole
     * Android configuration into `kotlin { }`, which is why the `android { }` block that used
     * to be at the foot of this file is gone. What was in it that is genuinely an
     * *application's* — the applicationId, the version, the signing config, the launcher icons
     * and the manifest — moved to `:androidApp`, along with `MainActivity`.
     */
    android {
        // Not `game.vinto.app`: that belongs to `:androidApp`, which is the *application*,
        // and a namespace has to be unique across every module in the merge. The Kotlin
        // package is untouched — a namespace only names the generated R class and the
        // library's own manifest, and nothing here has either.
        namespace = "game.vinto.app.ui"
        compileSdk = libs.versions.androidCompileSdk.get().toInt()
        minSdk = libs.versions.androidMinSdk.get().toInt()

        // This module is the one that calls java.time (`nowIso()`, `AndroidStorage.android.kt`),
        // and minSdk 24 predates it. The rewrite itself happens in `androidApp`, which dexes
        // everything; declaring it here as well writes it into this library's AAR metadata, so an
        // application that dropped it would fail `checkAarMetadata` rather than ship the
        // Android 7 crash again. `coreLibraryDesugaring` below is its other half.
        enableCoreLibraryDesugaring = true

        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }

        // Host tests (`:composeApp:testAndroidHostTest`), plain JVM against android.jar's
        // constants and `sentry-android`'s options, no device and no Robolectric: what only
        // `SentryAndroidOptions` and `ApplicationExitInfo` can say, which the JVM suites cannot
        // see (`src/androidHostTest`, as games-core's).
        withHostTest {}
    }

    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        browser()
        binaries.executable()

        // Every call into JavaScript from Kotlin/Wasm now needs this opt-in, and there are
        // 33 of them across the seven `*.wasmJs.kt` actuals — sockets, storage, the share
        // sheet, the crash hook, the beacon, the sounds. Annotating each one would be 33
        // copies of a decision that was made once, by choosing to have a browser target at
        // all: there is no non-experimental way to reach `fetch` or `localStorage` from
        // Wasm, so a per-use opt-in carries no information a reader could act on.
        //
        // Scoped to this target rather than set globally, because that is exactly the scope
        // of the claim — the JVM, Android and iOS actuals do not touch this API and should
        // not be quietly opted in to anything.
        compilerOptions {
            optIn.add("kotlin.js.ExperimentalWasmJsInterop")
            // Library code keeps its mappings in the source map too, though its sources are not on
            // this machine: a web crash's frames in coroutines or Compose then read as a file and a
            // line rather than a bare name (`tools/wasm-symbols.mjs`). Only the map changes; the
            // module is byte-identical with and without it, measured.
            freeCompilerArgs.add("-Xwasm-source-map-include-mappings-from-unavailable-sources")
        }
    }

    if (isMacOs) {
        // A static framework is what `iosApp` embeds. `baseName` is the module name Swift
        // imports, so changing it means editing the Xcode project too.
        listOf(iosArm64(), iosSimulatorArm64()).forEach { iosTarget ->
            iosTarget.binaries.framework {
                baseName = "ComposeApp"
                isStatic = true
            }
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.material3)
            implementation(libs.compose.ui)
            implementation(libs.compose.components.resources)

            // The branded QR on the invite and the share row. Same library, same version and the
            // same rules as every other game in the portfolio (`games.core.share.QrChip`), which
            // this repository cannot depend on directly: it has no games-core dependency.
            implementation(libs.qrose)

            // The game itself. `shared:client` brings the engine and the bots with it, so a
            // single-player game needs nothing else — no network dependency appears here,
            // and `NoNetworkGuardTest` is what keeps that true.
            implementation(project(":shared:client"))
            // The room code's shape, so a mistyped invite link fails on the device rather
            // than costing the registry a round trip — and so the client and the Worker
            // cannot disagree about what a code looks like. `shared:room` cannot be used
            // here: it targets only jvm and js.
            implementation(project(":shared:protocol"))
            implementation(libs.kotlinx.coroutines.core)

            // The serialization *runtime*, for types this module does not itself serialize.
            //
            // `Surface`, `FunnelStep`, `Difficulty`, `Pace`, `ThemeChoice` and the rest are
            // `@Serializable` enums declared in `shared:*`, which keep the runtime as an
            // `implementation` dependency and so do not expose it. Reading one of their
            // *companions* — which is what `Surface.SOLO` compiles to — needs the runtime on
            // this module's classpath, because from Kotlin 2.4 the serialization plugin makes
            // those companions implement `kotlinx.serialization.internal.SerializerFactory`.
            //
            // It compiled before because the older plugin generated no such supertype, so the
            // missing dependency was invisible rather than absent. On Kotlin 2.4 it is a wall
            // of "Cannot access 'SerializerFactory' ... check your module classpath", and it
            // surfaces on **wasmJs first** — the JVM and Android classpaths happen to carry
            // the runtime by another route.
            implementation(libs.kotlinx.serialization.json)
        }
        androidMain.dependencies {
            // The Android socket actual (net/Net.android.kt): the platform’s de-facto
            // WebSocket — java.net.http never shipped in the Android SDK.
            implementation(libs.okhttp)
            implementation(libs.androidx.activity.compose)
            // The one thing this app sells. See `Support.kt` for why a single fixed price and
            // not an amount somebody types.
            implementation(libs.play.billing)
            // `sentry-android` is declared in the `dependencies` block below this one, because
            // excluding a module needs a form this block does not take.
        }
        getByName("jvmAndroidMain").dependencies {
            // The SDK's JVM core: the types `PhoneReports.kt` is written against. On Android it
            // arrives with `sentry-android` anyway; on the JVM nothing calls it outside the tests,
            // since the desktop window keeps the hand-built reporter (design D1).
            implementation(libs.sentry.core)
        }
        jvmMain.dependencies {
            implementation(compose.desktop.currentOs)
        }

        // The capture code: the store screenshots' scenes and the handle that names them, in
        // `src/captureMain` (CLAUDE.md, "The capture build"). Compiled into the desktop, whose window
        // and tests ship nowhere and render the scenes; into the iOS framework of Xcode's Capture
        // configuration; and, through `androidApp`'s `capture` build type, into the Android capture
        // build. Never into the web, which ships, nor into any store or debug build.
        jvmMain { kotlin.srcDir("src/captureMain/kotlin") }
        // iosMain (the default hierarchy) appears after this block runs, so it is matched lazily:
        // `named("iosMain")` here fails the configuration (KGP 2.4, KatyaFM's S-7).
        matching { it.name == "iosMain" && captureFramework }.configureEach {
            kotlin.srcDirs("src/captureMain/kotlin", "src/captureIos/kotlin")
        }
        // Matched lazily, as iosMain is: the host test's source set comes from `withHostTest`.
        matching { it.name == "androidHostTest" }.configureEach {
            dependencies { implementation(kotlin("test")) }
        }
        // The web proof's trigger (vinto/sentry-7817278407-original-failure): a coroutine whose
        // handler throws, in `src/webProofMain`. Compiled into the desktop's tests, which run it
        // through the app's real crash path and ship nowhere.
        jvmTest { kotlin.srcDir("src/webProofMain/kotlin") }
        // It joins the web only in a proof build asked for by name, `-Pvinto.webProof=true`, served
        // on one Mac and never published; a published dist is searched for its marker all the same
        // (`tools/web-proof-check.mjs`, run by both web workflows). `Main.kt` calls
        // `afterReporterInstalled()`, and the build picks the file that defines it: the proof's,
        // which reads `?proof=coroutine`, or the one every other build compiles, which does nothing.
        // Chosen here rather than by the proof registering itself, because Kotlin/Wasm runs a
        // file's top-level initialisers only when something in that file is used.
        // Matched lazily, as iosMain is above.
        matching { it.name == "wasmJsMain" }.configureEach {
            if (webProof) {
                kotlin.srcDirs("src/webProofMain/kotlin", "src/webProofWasmJs/kotlin")
            } else {
                kotlin.srcDir("src/webShipWasmJs/kotlin")
            }
        }
        jvmTest.dependencies {
            implementation(kotlin("test"))
            // Named directly rather than through `compose.uiTest`, which is deprecated and
            // whose accessor additionally required an `ExperimentalComposeLibrary` opt-in
            // that was itself deprecated. Two warnings, one line.
            implementation(libs.compose.ui.test)
            implementation(compose.desktop.currentOs)
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}

dependencies {
    // The other half of `enableCoreLibraryDesugaring`: the java.time backport L8 rewrites calls to.
    coreLibraryDesugaring(libs.desugar.jdk.libs)

    // Android reports through the Sentry SDK (`CrashPipe.android.kt`, and the change
    // `report-through-the-sentry-sdk`): core and NDK, so an ANR or a native crash is caught as well
    // as a Kotlin one. Without session replay, which records the screen: replay is not something
    // this app does, and leaving its module out is the one way to be sure it never starts.
    "androidMainImplementation"(libs.sentry.android) {
        exclude(group = "io.sentry", module = "sentry-android-replay")
    }
}

/**
 * One JVM per test class.
 *
 * These are Compose *desktop* tests: each one stands up a real Skia surface on the AWT event
 * thread, and they share that thread with each other when they share a JVM. Sharing it turned
 * out to be a coin flip — with the whole suite in one process, a later test would deadlock
 * about two runs in three, the worker waiting inside `EventQueue.invokeAndWait` while the AWT
 * thread sat blocked on a Compose lock, and no test ever failed: the suite simply stopped.
 * Measured at 4 hangs in 6 runs, in a suite that is otherwise green in under half a minute.
 *
 * Forking per class costs a JVM start apiece and buys a suite that finishes every time, which
 * is the only kind that can guard anything. It is not a diagnosis of the underlying race —
 * that is Compose's to answer — it is a refusal to share the thread that races.
 */
tasks.withType<Test>().configureEach {
    forkEvery = 1
}

/**
 * The card art and the four player portraits. One deck, one set of faces: a second, plainer
 * deck for a second client would make them look like a different game rather than the same one.
 *
 * The `drawable/card_…xml` faces are **generated** — `python3 tools/make-card-faces.py` writes
 * both those and the SVG preview in `tools/card-faces/` from one source, so an edit made here is
 * lost on the next run. Change the generator.
 */
compose.resources {
    publicResClass = true
    packageOfResClass = "game.vinto.app.art"
    generateResClass = always
}

/**
 * The golden screenshots are excluded on CI, and the exclusion is not laziness.
 *
 * `ScreenshotTest` writes any missing golden from the live rendering and passes — the
 * bootstrap protocol described in `src/jvmTest/goldens/README.md`. The goldens *are* committed
 * — a picture nobody but its author can see is not a review — but committing them does not
 * make the check runnable here: glyph rasterization differs between JVMs and hosts, so a
 * runner's rendering and a maintainer's would disagree by more than the tolerance allows, and
 * a runner that deleted the goldens first would simply write its own and report success.
 *
 * Every other Compose suite — the composition tests, `FullGameUiDeepTest`, the contrast and
 * font-coverage checks — runs on CI, because those assert behaviour rather than pixels.
 *
 * Run them locally with `-Pscreenshots`, or on any machine where `CI` is unset.
 */
tasks.withType<Test>().configureEach {
    val screenshotsRequested = providers.gradleProperty("screenshots").isPresent
    val onCi = providers.environmentVariable("CI").isPresent
    if (onCi && !screenshotsRequested) {
        filter {
            excludeTestsMatching("game.vinto.app.ScreenshotTest")
            isFailOnNoMatchingTests = false
        }
    }
}

/**
 * The web client's shell is an input to the JVM test suite.
 *
 * `WebShellTest` reads `src/wasmJsMain/resources` off the disk — the page, its icons, the
 * manifest and the two Pages config files — because nothing else in this build ever looks at
 * them: `kmp-web` compiles the client and no job serves it. Without this, editing the page
 * leaves `jvmTest` UP-TO-DATE and the check silently does not run, which is a worse failure
 * than not having the check: a green tick over an unread file. Found by breaking the page on
 * purpose and watching the suite pass in 766 ms.
 */
tasks.withType<Test>().configureEach {
    inputs.dir(layout.projectDirectory.dir("src/wasmJsMain/resources"))
        .withPropertyName("webShell")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    // And the hosting config, for the same reason and caught the same way: `WebShellTest`
    // asserts the deployed route matches `INVITE_HOST`, and without this the probe that
    // breaks the route passes in under a second because nothing invalidated the task.
    inputs.dir(layout.projectDirectory.dir("cloudflare"))
        .withPropertyName("webHostingConfig")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    // And the browser source set, which `WasmFetchOptionsTest` reads. Third time this trap
    // has appeared: a suite that reads files off disk is UP-TO-DATE when those files change,
    // so it silently does not run and its probe "passes" in under a second. Any test that
    // reads a directory has to declare it.
    inputs.dir(layout.projectDirectory.dir("src/wasmJsMain/kotlin"))
        .withPropertyName("wasmSources")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    // And the three files that carry the app's store identity, which `AppIdentityTest` reads
    // and none of which this module owns: the Android application's build script, the Xcode
    // project, and the release tooling's config. Fourth time — and this one was caught the
    // same way as the others, by reverting an iOS bundle id and watching the suite report
    // success in one second.
    listOf(
        "androidApp/build.gradle.kts" to "androidIdentity",
        "iosApp/iosApp.xcodeproj/project.pbxproj" to "appleIdentity",
        "vydanne.config.mjs" to "releaseIdentity",
    ).forEach { (path, name) ->
        inputs.file(rootProject.layout.projectDirectory.file(path))
            .withPropertyName(name)
            .withPathSensitivity(PathSensitivity.RELATIVE)
    }
}

/**
 * The desktop app, which is a development tool rather than a product.
 *
 * There is no desktop release and none is planned — this exists so a UI change can be looked
 * at in seconds instead of after an emulator boot, and because the sounds cannot be checked
 * from a headless test suite (ROOM.md §6i step 1 asks for exactly that and, until now, named
 * something that did not exist).
 *
 *     ./gradlew :composeApp:run
 */
compose.desktop {
    application {
        mainClass = "game.vinto.app.MainKt"
    }
}

/**
 * Where a crash is reported: a build input, never a source constant, and never in git.
 *
 * It was `private const val SENTRY_DSN = ""` in `App.kt`, which meant crash reporting was off
 * in every build there had ever been, the one that shipped included. Then the project's own DSN
 * was committed here as the default, so that every build reported somewhere. That is reversed
 * (owner, 2026-12-07: "Keep it out of the repo"), for a reason that cost real reports: on
 * 2026-11-30 the project's key was rotated, because strangers' dev servers had reported into the
 * live project through a committed DSN (the room had the same fault, VINTO-3A/3B, and
 * .github/workflows/deploy-room.yml now takes its DSN from a secret). The room moved to the new
 * key; the clients' committed copy kept the removed one, and every Android, iOS and web build
 * reported nowhere without a sound (kirunak bug vinto/sentry-dsn-key-gone).
 *
 * So the DSN is, in order: the Gradle property `vinto.sentryDsn`, the environment variable
 * `VINTO_SENTRY_DSN` (CI: the repository secret of that name), the `vinto.sentryDsn` line of
 * the root `local.properties` (gitignored, beside `sdk.dir`), or none. An explicitly empty value
 * (`-Pvinto.sentryDsn=`, `VINTO_SENTRY_DSN=`) is a value: reporting off, whatever
 * local.properties says, which is what a test that must not talk to the network passes.
 *
 * A build that reaches a player refuses to build without one (`checkReleaseSentryDsn` below), so
 * a missing or mistyped DSN stops a release instead of shipping silence. Debug builds, the capture
 * build, the desktop window and every test still build without one.
 * Scripts/no-sentry-dsn-in-source.test.mjs fails while a real DSN is tracked anywhere in git.
 * DEPLOYMENT.md §7a is the maintainer's copy of this.
 */
val clientSentryDsn: Provider<String> =
    providers.gradleProperty("vinto.sentryDsn")
        .orElse(providers.environmentVariable("VINTO_SENTRY_DSN"))
        .orElse(
            // `fileContents`, so the configuration cache sees the file as an input and an edit to it
            // reconfigures; a file read at configuration time any other way would be cached stale.
            providers.fileContents(rootProject.layout.projectDirectory.file("local.properties")).asText
                .map { text -> Properties().apply { load(text.reader()) }.getProperty("vinto.sentryDsn") },
        )
        .orElse("")
        .map { it.trim() }

/**
 * Refuses a build that reaches a player with no DSN, or one that is not `https://key@host/project`.
 *
 * A task the player-facing tasks depend on, rather than a check at configuration time, so that
 * configuring the project (an IDE sync, `./gradlew help`, a test run) never needs a DSN. It waits
 * on nothing, so Gradle runs it among the first and a refused release stops before the long
 * compile rather than after it. Wired from here to the release iOS
 * frameworks and the production web distribution, and from `androidApp` to its `release`
 * build type.
 */
abstract class CheckReleaseSentryDsn : DefaultTask() {

    @get:Input
    abstract val dsnUsable: Property<Boolean>

    @TaskAction
    fun check() {
        if (!dsnUsable.get()) {
            throw GradleException(
                "No Sentry DSN for a release build: put vinto.sentryDsn=https://… in local.properties, " +
                    "or set VINTO_SENTRY_DSN (CI: the repository secret of that name).",
            )
        }
    }
}

val checkReleaseSentryDsn =
    tasks.register<CheckReleaseSentryDsn>("checkReleaseSentryDsn") {
        description = "Fails when a build that reaches a player has no usable Sentry DSN."
        group = "verification"
        // A boolean, not the DSN: the task's input is whether there is one, and nothing more.
        dsnUsable.set(clientSentryDsn.map { Regex("""https://[^@\s]+@[^/\s]+/\d+""").matches(it) })
    }

/**
 * The iOS frameworks a player runs: every release link, which Xcode's Release configuration (so
 * every archive and the release smoke) builds through `embedAndSignAppleFrameworkForXcode`.
 * Except under the Capture configuration, which links a release framework too
 * (`KOTLIN_FRAMEWORK_BUILD_TYPE: release` in iosApp/project.yml) and never ships. And the
 * production web distribution, which is what deploy-web.yml publishes. The development
 * webpack, the development server and the debug frameworks build with none.
 */
tasks.matching { task ->
    val iosRelease = task.name.startsWith("linkRelease") && task.name.contains("FrameworkIos")
    val web = task.name == "wasmJsBrowserDistribution" || task.name == "wasmJsBrowserProductionWebpack"
    (iosRelease && !captureFramework) || web
}.configureEach {
    dependsOn(checkReleaseSentryDsn)
}

abstract class GenerateBuildInfo : DefaultTask() {

    @get:Input
    abstract val sentryDsn: Property<String>

    @get:Input
    abstract val buildNumber: Property<String>

    @get:Input
    abstract val buildCommit: Property<String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val packageDir = outputDir.get().asFile.resolve("game/vinto/app")
        packageDir.mkdirs()
        packageDir.resolve("BuildInfo.kt").writeText(
            """
            |// Generated by :composeApp:generateBuildInfo — do not edit.
            |package game.vinto.app
            |
            |/**
            | * The Sentry DSN this build reports to, or empty for a build that reports nowhere.
            | *
            | * Supplied by `-Pvinto.sentryDsn=`, `VINTO_SENTRY_DSN` or local.properties; see
            | * composeApp/build.gradle.kts for why it is not a source constant.
            | */
            |internal const val SENTRY_DSN: String = "${sentryDsn.get().replace("\"", "\\\"")}"
            |
            |/**
            | * The build number this was built from — the same commit count `androidApp` uses for
            | * `versionCode` and `Scripts/build-number.sh` prints for the stores, so the number a
            | * player reads back off the home screen is the one a crash report can be matched to.
            | */
            |internal const val BUILD_NUMBER: String = "${buildNumber.get()}"
            |
            |/**
            | * The commit this was built from, short.
            | *
            | * The build number is a *count* of commits, which names a revision only while the
            | * build came off master with a clean tree — and a crash report has to be readable
            | * when it did not. So the revision itself rides along, and a report can be opened
            | * against the code that produced it rather than against the code of the day.
            | *
            | * `unknown` outside a git checkout, which is a release tarball or a CI archive.
            | */
            |internal const val BUILD_COMMIT: String = "${buildCommit.get()}"
            |
            """.trimMargin(),
        )
    }
}

/**
 * Kept identical to `OFFSET` in `Scripts/build-number.sh` and to `androidApp`'s own constant.
 *
 * Three copies of one number is two too many, and the reason is the same each time: Gradle
 * cannot shell out to a `.sh` on Windows, where this module is expected to build. It is a
 * constant that never changes again, and the documented release command passes `-PversionCode`
 * anyway — this branch only serves a build that names no version.
 */
private val BUILD_NUMBER_OFFSET = 100

val generateBuildInfo =
    tasks.register<GenerateBuildInfo>("generateBuildInfo") {
        description = "Writes the build-time constants a common source set cannot get from BuildConfig."
        // The same source as androidApp's versionCode, deliberately: a build number that a
        // player can read but nothing can be matched to is worse than none. `providers.exec`
        // because the configuration cache is on and shelling out any other way fails the build.
        // `+ BUILD_NUMBER_OFFSET`, the same constant `Scripts/build-number.sh` and
        // `androidApp/build.gradle.kts` carry: master's history was cherry-picked rather than
        // merged, so its plain commit count sits below build numbers already on both stores.
        // Without it the web footer disagreed with the phones about which build it was.
        // Copied into a local before the provider chain: a lambda that reads the script-level
        // constant captures the script itself, which the configuration cache cannot serialise.
        val offset = BUILD_NUMBER_OFFSET
        buildNumber.set(
            providers.gradleProperty("versionCode").orElse(
                providers.exec { commandLine("git", "rev-list", "--count", "HEAD") }
                    .standardOutput.asText.map { (it.trim().toIntOrNull() ?: 0) + offset }
                    .map { it.toString() },
            ).orElse("1"),
        )
        buildCommit.set(
            providers.exec { commandLine("git", "rev-parse", "--short", "HEAD") }
                .standardOutput.asText.map { it.trim().ifEmpty { "unknown" } }
                .orElse("unknown"),
        )
        sentryDsn.set(clientSentryDsn)
        outputDir.set(layout.buildDirectory.dir("generated/build-info/kotlin"))
    }

kotlin.sourceSets.commonMain.get().kotlin.srcDir(generateBuildInfo)

/**
 * What the Compose compiler thought of each composable, when asked.
 *
 * Off by default and switched on with `-PcomposeMetrics`, because it writes a file per
 * module per compilation and there is no reason to pay for that on every build.
 *
 * It is here because this client's web bundle is 3.7 MB gzipped — a number the product owner
 * accepted rather than liked (`PLATFORM-GATE.md`, design D1a) — and because a table that
 * animates a whole round recomposes a great deal. Both of those are guesses until something
 * measures them. The reports say which composables are skippable and which are not, and
 * which parameters are unstable; the usual answer for a codebase like this one is a handful
 * of types that Compose cannot prove stable across a module boundary.
 *
 *     ./gradlew :composeApp:assembleDebug -PcomposeMetrics
 *     # then read the *-composables.txt files under build/compose/reports/
 *
 * Deliberately measurement only: no stability configuration file yet. Declaring a type stable
 * is a promise the compiler then trusts without checking, and making that promise about the
 * engine's state classes before reading a report would be guessing with the recomposition
 * correctness of the whole table as the stake.
 */
// Kotlin block comments NEST, and that once cost this file its tail. The KDoc above wrote a
// glob as `reports/` + `*-composables.txt` with no space between them; that `/*` opened a
// second comment, the `*/` below closed only the inner one, and everything after it —
// `composeCompiler { }` included — was comment. Silently: the build succeeded, a
// `logger.lifecycle` here printed nothing, and a `tasks.register` here left a task Gradle
// reported as "not found in project ':composeApp'". It was first blamed on `composeCompiler`
// itself, which is why that wrong explanation stood here for a while. `BuildScriptCommentsTest`
// fails on it now rather than leaving it to be bisected a second time.
composeCompiler {
    if (providers.gradleProperty("composeMetrics").isPresent) {
        reportsDestination.set(layout.buildDirectory.dir("compose/reports"))
        metricsDestination.set(layout.buildDirectory.dir("compose/metrics"))
    }
}

/**
 * Keep the WebAssembly name section, so a web crash names the function it happened in.
 *
 * The Kotlin compiler emits a name section; `wasm-opt` strips it by default, and that is where
 * every Kotlin name in the web build was being lost. Without it a V8 stack frame can only say
 * `wasm-function[12345]`, which is the same failure iOS had before `CrashFrame`: Sentry titles
 * every crash after whichever frame they all share and two unrelated bugs arrive as one issue.
 *
 * `-g` is binaryen's "keep debug info". It adds no code — the section is pure names — so it
 * cannot change behaviour, only size.
 */
tasks.withType<org.jetbrains.kotlin.gradle.targets.wasm.binaryen.BinaryenExec>().configureEach {
    binaryenArguments.add("-g")
}

/**
 * A source map that describes the module that actually ships.
 *
 * The compiler writes `vinto-kmp-composeApp.wasm.map` for the module *before* `wasm-opt`, and the
 * plugin copies that map past the optimiser unchanged — so the only map in the build described
 * offsets that no longer exist, byte-identical in `kotlin/` and in `optimized/`. Handed the map,
 * `wasm-opt` carries every location through its passes and writes one for its own output; it
 * changes nothing about the code it emits (the module is byte-identical either way).
 *
 * That map is what `tools/wasm-symbols.mjs` turns into the debug file Sentry symbolicates web
 * crashes with, so a Kotlin file and line reach the report and not only a function name. It is
 * written beside the optimised module under its own name, `.optimized.map`, so nothing that copies
 * the compiler's map along can overwrite it.
 *
 * The compiler's map is cleaned first: `sourcesContent` is a list of nulls, and `wasm-opt` stops on
 * the first value that is not a string (`Assertion failed: isString()`).
 *
 * The arguments name the module rather than list the task's inputs. They were once built per file
 * from `inputFiles`, and with the configuration cache that listing is taken before anything is
 * compiled: on a clean checkout the directory is empty, so `wasm-opt` was handed no map and wrote
 * none, while a machine with an earlier build in `build/` found the file and passed. CI is the
 * clean checkout, so every preview failed in `tools/wasm-symbols.mjs`. Naming the module needs no
 * listing, and the check below stops the build if the compiler ever emits another one.
 */
tasks.withType<org.jetbrains.kotlin.gradle.targets.wasm.binaryen.BinaryenExec>()
    .matching { it.name == "compileProductionExecutableKotlinWasmJsOptimize" }
    .configureEach {
        val module = "${rootProject.name}-${project.name}.wasm"
        val cleaned = temporaryDir.resolve("$module.map")
        val optimised = outputDirectory
        // A plain `provider`, not `outputDirectory.map`: a provider derived from the task's own output
        // carries the task as its producer, and an argument that depends on its own task is a cycle.
        binaryenArguments.addAll(
            provider {
                val map = optimised.get().file("$module.optimized.map").asFile
                listOf("--input-source-map", cleaned.path, "--output-source-map", map.path)
            },
        )
        doFirst {
            val names = inputFiles.files.map { it.name }
            check(names == listOf(module)) {
                "wasm-opt's source-map arguments name $module alone, and its inputs are $names. " +
                    "Each module needs its own map, so this has to change before the build can ship."
            }
            val map = File("${inputFiles.singleFile.path}.map")
            check(map.isFile) { "$map is missing, so the web build's crashes could not be read back to a line" }
            // Read as text, never `parse(File)`: past 2 MB that overload hands the file to Groovy's streaming
            // parser, which throws ArrayIndexOutOfBoundsException when a string straddles its 10,000-char
            // buffer. The map crossed 2 MB with Compose 1.12.2, and deploy-web failed here from that commit on.
            @Suppress("UNCHECKED_CAST")
            val json = groovy.json.JsonSlurper().parseText(map.readText()) as MutableMap<String, Any?>
            listOf("sourcesContent", "ignoreList", "x_google_ignoreList").forEach(json::remove)
            cleaned.writeText(groovy.json.JsonOutput.toJson(json))
        }
    }

// The portfolio's test convention: the everyday, deep and all suites and the slow-test guard (its header).
apply(from = rootProject.file("gradle/tests.gradle.kts"))
