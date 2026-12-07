import java.util.Properties

/**
 * The Android application: a manifest, an activity, and the launcher's idea of what this is.
 *
 * It exists because **AGP 9 will not let `com.android.application` share a module with the
 * Kotlin Multiplatform plugin** — "move the usage of 'com.android.application' into a separate
 * subproject", in its own words, with no property to bypass it the way the library plugin has
 * one. So `composeApp` is now a KMP *library* holding the whole UI and every `actual`, and
 * this is the thing Android launches.
 *
 * That turns out to be the arrangement the repository already had on the other side: `iosApp`
 * is a thin Xcode project embedding `composeApp`'s framework, and this is its counterpart.
 * The asymmetry was the accident; the symmetry is the fix.
 *
 * What lives here is only what an *application* is: the manifest, `MainActivity`, the launcher
 * icons and the window theme, the applicationId and version, and the signing config. Every
 * `expect`/`actual` for Android — storage, sockets, sound, haptics, the back button, the crash
 * hook — stays in `composeApp/src/androidMain`, because those are the library's platform half
 * rather than the app's.
 */
plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeCompiler)

    /**
     * The Compose Multiplatform plugin, on a module that composes almost nothing.
     *
     * It is here for **resources**, not for the compiler. `composeApp` declares every string,
     * every card and every portrait under `composeResources/`, and it is the Compose plugin
     * applied to the *packaging* module that collects a dependency's resources into the APK.
     * Without it the build succeeds, the APK is well-formed, and it contains not one of them
     * — the first `Res.string` lookup throws and the app dies on the launcher.
     *
     * That is exactly what happened on the first build after the module split, and nothing
     * caught it: the JVM tests read resources off the classpath, so they passed, and the only
     * thing that can see the gap is an APK on a device.
     */
    alias(libs.plugins.composeMultiplatform)

    /**
     * The Sentry Gradle plugin, for the R8 mapping and nothing else.
     *
     * It is the portfolio's standard answer — `game-deduction`, `game-dots` and `asilak` all
     * apply it — and it is the recommended one because it does the half a build phase cannot: as
     * well as uploading `mapping.txt` it writes the mapping's UUID into the app's assets, which
     * is what the SDK names in every event so that Sentry knows WHICH mapping to read it through.
     *
     * `autoInstallation` is off, as in every game: `composeApp` declares `sentry-android` at
     * gulnya's pin (`CrashPipe.android.kt`), and the plugin would add a version of its own.
     */
    alias(libs.plugins.sentryAndroid)
}

// No `org.jetbrains.kotlin.android`: AGP 9 has built-in Kotlin support and refuses the plugin
// outright ("no longer required for Kotlin support since AGP 9.0").

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    // The game, and everything under it. `composeApp` brings the Compose UI, the session, the
    // engine and the bots; this module adds an Activity and nothing else.
    implementation(project(":composeApp"))
    implementation(libs.androidx.activity.compose)
    // The launch screen, the same on every Android the game runs on: the icon's V on the felt
    // (`Theme.Vinto.Launch` in res/values/themes.xml).
    implementation(libs.androidx.core.splashscreen)
    // The other half of `isCoreLibraryDesugaringEnabled`: the java.time backport L8 rewrites calls to.
    coreLibraryDesugaring(libs.desugar.jdk.libs)

    // Play's SDK report flagged `androidx.fragment:fragment` on build 526: it resolves to 1.1.0,
    // which is six years old. Nothing here uses a Fragment — this is one Activity and Compose —
    // and it arrives transitively from `play-services-base`, which Play Billing brings, and
    // which asks for 1.0.0. So it cannot be fixed by moving what we depend on: Billing is
    // already on the newest there is (9.1.0), and it is the chain below it that is old.
    //
    // A constraint rather than a forced resolution strategy, so it raises a floor and does not
    // pin a ceiling: whenever that chain does start asking for something newer, it wins.
    constraints {
        implementation("androidx.fragment:fragment:1.9.0") {
            because("Play flags fragment 1.1.0; nothing here uses Fragments, it rides in under Billing")
        }
        implementation("com.google.android.gms:play-services-base:18.10.1") {
            because("the same chain, one level up — 18.5.0 is what asks for the old fragment")
        }
    }
}

/**
 * Kept identical to `OFFSET` in `Scripts/build-number.sh`, which carries the reasoning: master's
 * history was cherry-picked rather than merged, so its plain commit count is lower than the builds
 * already on both stores, and Play reserves every versionCode it has ever seen.
 *
 * The duplication is deliberate and narrow. Shelling out to a `.sh` from Gradle would not run on
 * Windows, where this module is expected to build; the constant is one number that never changes
 * again, and the documented release command passes `-PversionCode="$(Scripts/build-number.sh)"`
 * anyway, so this branch only serves a local build that names no version.
 */
val BUILD_NUMBER_OFFSET = 100

/**
 * The build number: the git commit count plus [BUILD_NUMBER_OFFSET], monotonic and needing no
 * stored state, and the same number the iOS archive stamps in with
 * `CURRENT_PROJECT_VERSION="$(Scripts/build-number.sh)"`. Play refuses an upload whose versionCode
 * does not strictly exceed the last one on the track.
 *
 * `-PversionCode=` overrides it, which is what a shallow CI checkout needs: counting commits in a
 * truncated clone is not monotonic.
 * `providers.exec` rather than a plain shell-out because the configuration cache is on.
 */
// IT FAILS RATHER THAN GUESSING. The old `getOrDefault(1)` meant a tree without usable git history
// produced versionCode **1** silently: the build went green and the artifact was named after a
// number that resolves to no commit. That exact fallback archived Vodar 1.2 as build 1 into App
// Store review on 2026-09-04. A build that stops is a five-minute problem; a build that ships an
// untraceable number is permanent. Escape hatch, spelled like `Scripts/build-number.sh`'s:
// `-PversionCode=<n>` or `BUILD_NUMBER=<n>`.
val buildNumber: Int = (project.findProperty("versionCode") as String?)?.toIntOrNull()
    ?: providers.environmentVariable("BUILD_NUMBER").orNull?.toIntOrNull()
    ?: run {
        fun git(vararg args: String): String? = runCatching {
            project.providers.exec { commandLine(*args) }.standardOutput.asText.get().trim()
        }.getOrNull()

        // A shallow clone counts only what it fetched, so it yields a plausible, wrong, SMALLER
        // number — worse than none, because nothing about it looks wrong.
        check(git("git", "rev-parse", "--is-shallow-repository") != "true") {
            "shallow clone — the commit count would be wrong (CI needs fetch-depth: 0). " +
                "Pass -PversionCode=<n> or BUILD_NUMBER=<n> if this is deliberate."
        }
        val count = git("git", "rev-list", "--count", "HEAD")?.toIntOrNull()
        checkNotNull(count) {
            "not a git checkout, so there is no commit count to build a versionCode from. " +
                "Pass -PversionCode=<n> or BUILD_NUMBER=<n> if this is deliberate (exported tree)."
        }
        count + BUILD_NUMBER_OFFSET
    }

/** The human semver, bumped by hand at a release. `VersionTest` holds it to `Version.kt`. */
val MARKETING_VERSION = "1.2"

/**
 * What the AAB is actually CALLED.
 *
 * AGP names the artifact after the Gradle module, and every game in this portfolio calls that
 * module `androidApp` or `composeApp` — so Vinto, Palon and Niva all emit `androidApp-release.aab`.
 * That is not cosmetic: send two to a tester and the second silently overwrites the first, and a
 * file found a week later cannot be identified without installing it.
 *
 * `vinto-1.0-402-release.aab`: which game, which marketing version, which build, which type.
 * The same shape `game-dots` uses, for the same reason.
 */
base {
    archivesName.set("vinto-$MARKETING_VERSION-$buildNumber")
}

android {
    namespace = "game.vinto.app"
    compileSdk = libs.versions.androidCompileSdk.get().toInt()

    defaultConfig {
        // The identity both stores know this app by, and the one thing here that can never
        // be changed after a release: Android treats a different applicationId as a different
        // app, so a rename post-launch abandons every install and every review. It is
        // `app.kupalinka.vinto` to sit under the studio's domain, alongside the two hostnames
        // the game already answers on — and it was changed while 9.10 had not shipped, which
        // is the only window in which it is free.
        //
        // `namespace` above is deliberately NOT this. That is the package R and BuildConfig
        // are generated into, it matches the Kotlin source, and AGP has never required the two
        // to agree.
        applicationId = "app.kupalinka.vinto"
        minSdk = libs.versions.androidMinSdk.get().toInt()
        targetSdk = libs.versions.androidTargetSdk.get().toInt()
        // The build number, and it is NEVER hand-edited — see VERSIONING.md. Play refuses an
        // upload whose versionCode does not strictly exceed the last one on the track, and the
        // commit count is monotonic for free, needs no stored state, and gives the same number
        // to the iOS archive built from the same commit.
        //
        // `-PversionCode=` overrides it, which is what a shallow CI checkout needs: counting
        // commits in a truncated clone is not monotonic. A tree with no git at all falls back
        // to 1 rather than failing the build.
        // `providers.exec` rather than a plain `"git".execute()`: the configuration cache is ON
        // in this build (gradle.properties says why), and shelling out at configuration time any
        // other way is a cache violation that fails the build rather than degrading it.
        versionCode = buildNumber

        // The human semver, bumped by hand at a release and deliberately NOT synced with iOS.
        // Stores gate uploads on the build number rising within a marketing version; they do not
        // care that two platforms share one, and forcing lockstep would mean burning a version on
        // one platform to match the other.
        versionName = MARKETING_VERSION

        // Two constants the `capture` build type below turns off, and nothing else does. R8 folds
        // each, so the store builds keep the code they guard and the capture build loses it: no
        // crash reports from a build that only ever photographs scenes (`VintoApplication`), and
        // no Play Billing connection from an app id with no products (`MainActivity`).
        buildConfigField("boolean", "CRASH_REPORTS", "true")
        buildConfigField("boolean", "STORE", "true")
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // minSdk 24 predates java.time (API 26), and `nowIso()` in composeApp's
        // `AndroidStorage.android.kt` is `java.time.Instant.now()`. Every crash report reads it,
        // the non-fatal ones included, so on Android 7.0 and 7.1 the first report (a lost socket
        // is enough) threw NoClassDefFoundError inside the reporter and ended the app — shipped in
        // 1.1, build 656. This is the module whose dexing rewrites the calls, composeApp's
        // included, so this line is the fix; composeApp declares it too, as a guard.
        isCoreLibraryDesugaringEnabled = true
    }

    /**
     * Signing a release build.
     *
     * Android will not install an unsigned APK, so `assembleRelease` needs a key even when
     * the destination is one developer's own phone. Two paths, and which one is taken
     * depends only on whether `keystore.properties` at the repository root exists:
     *
     *   * It does — a real upload key, named by that file (gitignored, and the file names
     *     the keystore rather than containing it). This is what a Play build uses.
     *   * It does not — the debug key, so a release build still assembles and installs on a
     *     machine that has never been given one. Such an APK is a real release build in
     *     every respect except *who* signed it: no debugger, no `debuggable` flag. It just
     *     cannot be published, and cannot be upgraded in place by a properly signed one
     *     later — Android treats a change of signing key as a different app.
     *
     * The fallback is the point. A build that fails on a missing secret makes "put it on my
     * phone" a task with a setup step in front of it, and the release variant then goes
     * untested until the day it has to work.
     */
    val keystore = rootProject.file("keystore.properties").takeIf { it.exists() }?.let { file ->
        Properties().apply { file.inputStream().use(::load) }
    }

    signingConfigs {
        if (keystore != null) {
            create("release") {
                storeFile = rootProject.file(keystore.getProperty("storeFile"))
                storePassword = keystore.getProperty("storePassword")
                keyAlias = keystore.getProperty("keyAlias")
                keyPassword = keystore.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        /**
         * R8 is ON, and it halves the download.
         *
         * The note here used to say "no shrinking yet: there is no release pipeline until phase 8,
         * and enabling R8 now would mean maintaining keep rules for code that is still being
         * ported." Both halves have expired — this IS phase 8, and the port finished — so it was
         * measured rather than argued about: **10.30 MB unminified against 5.93 MB with R8**, on
         * the same commit. For a card game that is the difference between a download somebody
         * waits for and one they do not.
         *
         * `proguard-rules.pro` is nearly empty and explains why at length: nothing here resolves a
         * class by name at runtime. Read it before adding a keep.
         *
         * `isShrinkResources` is safe alongside it for a reason worth knowing rather than
         * assuming: it removes unused Android `res/`, and every string, card and portrait this app
         * draws is an *asset* under `assets/composeResources/` instead. Verified on the bundle
         * rather than believed — 19 locale string tables, 19 drawables and 4 fonts are all still
         * inside the minified .aab.
         *
         * **The check R8 needs and a build cannot give it is a device.** Its failures are runtime
         * ones: the build stays green and the app dies on a screen. So the minified release was
         * walked on an Android 16 emulator on 2026-09-25 (build 632): a solo game from the peek to a
         * King declaring a card and that card played, leaving and **Continue** (the saved game,
         * which is serialization), Settings with the tip jar, How to play, and the online menu —
         * no crash and no ANR. A real phone is still ship-and-operate 3.3's to do.
         *
         * **And it cannot be switched off quietly.** `tools/check-minified.mjs` refuses a bundle R8
         * did not process, before every Play upload and in CI, which builds this release bundle.
         */
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
                ?: signingConfigs.getByName("debug")
        }

        /**
         * The capture build: the only one with the store screenshots' scenes in it.
         *
         * App Store guideline 2.5.19 is about what sits in a binary, so no store build and no
         * debug build carries the scenes or the handle that opens them (CLAUDE.md,
         * "The capture build"). This one does: optimised like
         * release, under its own id so it installs beside the store app and can never be
         * uploaded as it (vydanne refuses an id that is not its config's), signed with the debug
         * key, sending no crash report and asking no store. `CaptureActivity` is its entry, from
         * `src/capture`; the scenes come from `composeApp/src/captureMain` (the source set below).
         */
        create("capture") {
            initWith(getByName("release"))
            applicationIdSuffix = ".capture"
            versionNameSuffix = "-capture"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
            buildConfigField("boolean", "CRASH_REPORTS", "false")
            buildConfigField("boolean", "STORE", "false")
        }
    }

    // `composeApp` is a single-variant KMP library (`com.android.kotlin.multiplatform.library` has
    // no build types), so the scenes cannot be a build type of its own: this module compiles them
    // into the capture build alone, against `composeApp`'s public API (`App`, `Opening`).
    sourceSets.named("capture") {
        kotlin.directories.add(rootProject.file("composeApp/src/captureMain/kotlin").path)
    }
}

// After `android { }`, which is what creates the capture build type's configurations. The scenes
// stage real games, so they name the session, the engine's actions and coroutines, which reach
// this module through `composeApp` at run time only.
dependencies {
    "captureImplementation"(project(":shared:client"))
    "captureImplementation"(libs.kotlinx.coroutines.core)
    "captureImplementation"(libs.compose.runtime)
}

/**
 * Capture code ships in no store build (CLAUDE.md, "The capture build").
 *
 * Every APK and AAB this module packages, in every variant, is searched by Scripts/capture-check.mjs
 * inside the task that writes it, so no flag, property or excluded task drops the check, and a build
 * that cannot find or run it (the copy missing, no Node) fails. A store or debug build must not hold the
 * shared capture id anywhere; the capture build must hold it in its code, which proves the search
 * sees it there. Node from Homebrew, else the newest nvm install (this Mac's), else PATH's.
 */
val captureCheck = rootDir.resolve("Scripts/capture-check.mjs")
androidComponents.onVariants { variant ->
    val name = variant.name.replaceFirstChar(Char::uppercase)
    tasks.matching { it.name == "package$name" || it.name == "sign${name}Bundle" }.configureEach {
        val script = captureCheck
        val built = outputs.files
        val nvm = File(System.getProperty("user.home"), ".nvm/versions/node")
        inputs.file(script).withPropertyName("captureCheck")
        doLast {
            val files = built.asFileTree.matching { include("**/*.apk", "**/*.aab") }.files
            if (files.isEmpty()) throw GradleException("capture-check: $name packaged no APK or AAB to check")
            val nodes = listOf(File("/opt/homebrew/bin/node"), File("/usr/local/bin/node")) +
                nvm.listFiles().orEmpty().sortedDescending().map { File(it, "bin/node") }
            val node = nodes.firstOrNull { it.canExecute() }?.path ?: "node"
            files.forEach { file ->
                // Its report goes through Gradle's log: a daemon's own stdout reaches no build log.
                val process = ProcessBuilder(node, script.path, file.path).redirectErrorStream(true).start()
                val report = process.inputStream.bufferedReader().readText().trimEnd()
                val exit = process.waitFor()
                logger.lifecycle(report)
                if (exit != 0) throw GradleException("capture-check refused ${file.name} (exit $exit)")
            }
        }
    }
}

/**
 * Packaging the Compose resources by hand, because 1.12 does not.
 *
 * Compose Multiplatform 1.12 registers `copyAndroidMainComposeResourcesToAndroidAssets` in a
 * module using `com.android.kotlin.multiplatform.library` and never configures its
 * `outputDirectory`, so the task cannot run: *"property 'outputDirectory' doesn't have a
 * configured value"*. Nothing depends on it, so **the build succeeds and the APK contains not
 * one string, card or portrait** — and the first `Res.string` lookup throws, which is to say
 * the app dies on the launcher.
 *
 * Nothing in this repository could have caught it. The JVM suites read resources off the
 * classpath and pass; `assembleDebug` produces a well-formed APK; `:composeApp:jvmTest` is
 * 124 green. Only installing the thing finds the hole, which is why it took a person opening
 * it on a phone.
 *
 * So the layout the runtime expects — `assets/composeResources/<packageOfResClass>/…` — is
 * assembled here from the resources `composeApp` has already prepared. Delete all of this the
 * day the plugin configures its own task; the check that it is still needed is that the APK
 * contains `assets/composeResources/`.
 */
private val resPackage = "game.vinto.app.art"

/**
 * `Sync`, not `Copy`, and the difference is what keeps a DELETED resource out of the package.
 *
 * A `Copy` only ever adds: anything already sitting in the destination stays there, whatever the
 * source now contains. So a drawable removed from `composeApp/src/commonMain/composeResources/`
 * remains in `androidApp/build/generated/composeAssets/` from the previous build, gets picked up
 * by the asset merge, and **ships**. `Sync` mirrors the source instead, deleting what is no
 * longer in it.
 *
 * This was found rather than foreseen, on the first Play bundle ever built. The four seat
 * portraits had just been replaced — the old ones were derivative of somebody else's characters,
 * which is why they had to go (`brand/avatars/_shared.md`) — and `unzip -l` on the .aab showed
 * `avatar_donatello.png`, `avatar_leonardo.png`, `avatar_michelangelo.png` and
 * `avatar_raphael.png` all still inside it, next to the four replacements. The source tree was
 * clean, every test was green, and the bundle carried the exact files the release existed to
 * remove.
 *
 * Nothing else would have caught it. `git status` is clean, `grep` finds nothing, and the app
 * looks right because the code asks for the new names — the old bytes are simply along for the
 * ride. The only check that sees it is listing the archive, which is why that is now a step in
 * DEPLOYMENT.md rather than a thing somebody thought to do once.
 */
private val composeResourceAssets = tasks.register<Sync>("assembleComposeResourceAssets") {
    dependsOn(":composeApp:prepareComposeResourcesTaskForCommonMain")
    from(
        project(":composeApp").layout.buildDirectory
            .dir("generated/compose/resourceGenerator/preparedResources/commonMain/composeResources"),
    )
    into(layout.buildDirectory.dir("generated/composeAssets/composeResources/$resPackage"))
}

android {
    // A plain path, not a `Provider`: the Android source-set API refuses providers ("it is not
    // possible for Android Studio to determine if the Provider points to a directory that
    // contains generated files"). The ordering is carried by the task dependency below.
    //
    // `directories.add` rather than `srcDir`, which AGP 9 deprecates in favour of the mutable
    // set. Same effect, and one fewer warning on every configuration of this build.
    sourceSets.getByName("main").assets.directories.add(
        layout.buildDirectory.dir("generated/composeAssets").get().asFile.path,
    )
}

/**
 * So the assets exist before anything READS them, which is a wider set of tasks than it looks.
 *
 * This used to match only `merge*Assets`, which is what packages them, and that was enough for
 * every build anybody had run. **`bundleRelease` fails on it**, with two configuration errors
 * rather than a missing file:
 *
 *     Task ':androidApp:lintVitalAnalyzeRelease' uses this output of task
 *     ':androidApp:assembleComposeResourceAssets' without declaring an explicit or implicit
 *     dependency. This can lead to incorrect results being produced…
 *
 * `lintVital` is the release-only lint pass — it does not run for `assembleDebug` or for the JVM
 * suites — so the first thing that ever asked for it was the first Play bundle ever built. It
 * walks the merged asset directory to look for problems in it, which makes it a consumer of the
 * generated directory just as much as the packaging step is, and Gradle's dependency validation
 * refuses to guess the ordering.
 *
 * Matched on the name rather than by wiring the four tasks explicitly, because AGP names them per
 * variant (`lintVitalAnalyzeRelease`, `generateReleaseLintVitalReportModel`, and the plain `lint*`
 * pair) and a list of literals goes stale the first time a build type is added. The whole block
 * disappears the day Compose Multiplatform configures its own task — the header above says how to
 * tell whether that day has come.
 *
 * `ignoreCase` is load-bearing, and getting it wrong fixes exactly half the problem: AGP
 * capitalises the word where it sits mid-name (`generateReleaseLintVitalReportModel`) and not
 * where it starts one (`lintVitalAnalyzeRelease`). A `contains("Lint")` therefore silences one of
 * the two errors and leaves the other, which reads as the fix not having worked at all.
 */
tasks.matching {
    (it.name.startsWith("merge") && it.name.endsWith("Assets")) ||
        it.name.contains("lint", ignoreCase = true)
}.configureEach {
    dependsOn(composeResourceAssets)
}

/**
 * R8 mapping upload, so a minified release stack is readable.
 *
 * Without this a release frame is `a.b.c` and nothing more. The alternative we shipped first was
 * `-keepnames game.vinto.**`, which kept our names at a cost of 232 KB — it worked, and this is
 * better: full renaming comes back, and the names are restored by Sentry from the mapping instead
 * of being carried in every install.
 *
 * **Uploading is not enough on its own.** Sentry applies a mapping only to an event that names the
 * mapping's UUID in `debug_meta`. The plugin writes that UUID into
 * `assets/sentry-debug-meta.properties`, and `sentry-android` reads it and names it in every event.
 * The hand-built envelope used to do that half itself and put `debug_meta` after the event's
 * closing brace, where Sentry dropped it without a word, so no Android release stack was read
 * through its mapping until the SDK took over (`report-through-the-sentry-sdk`). Both halves or
 * neither — the same trap as iOS dSYMs, where uploading symbols achieves nothing unless the event
 * carries instruction addresses.
 *
 * org and project are named here rather than left to `~/.sentryclirc`. That global default was
 * once another app in the portfolio, so anything relying on it uploaded the wrong game's symbols.
 *
 * **Uploads run locally as well as on CI**, which is the point of using the plugin rather than a
 * hand-rolled step: the auth token is read from `SENTRY_AUTH_TOKEN` or `~/.sentryclirc`, whichever
 * exists, so one mechanism covers a developer's machine and a runner. With no token the upload is
 * skipped rather than failed, so a contributor without credentials can still build a release.
 */
sentry {
    org.set("echo-xl")
    projectName.set("vinto")
    autoUploadProguardMapping.set(true)

    // A debug build is not minified, so there is no mapping to upload and nothing to read back. The
    // capture build is, and sends no report for a mapping to read (`CRASH_REPORTS`), so neither has
    // one: nothing of a build no player runs reaches Sentry.
    ignoredBuildTypes.set(setOf("debug", "capture"))

    // See the plugins block: `composeApp` declares the SDK at gulnya's pin.
    autoInstallation { enabled.set(false) }

    // No bytecode rewriting. With the SDK on the classpath the plugin would otherwise wrap file
    // I/O and database calls in tracing spans, which this app does not collect, and turn every
    // `android.util.Log` call into a breadcrumb — text nobody wrote for a crash report, from
    // libraries as well as from us, attached to every event.
    tracingInstrumentation { enabled.set(false) }

    // The mapping is enough to read a stack, and source context would upload the source itself.
    includeSourceContext.set(false)
}

/**
 * A release that cannot be symbolicated does not get built.
 *
 * `autoUploadProguardMapping` above sounds like it guarantees this, and it does not. Measured,
 * with the upload task run directly: an **invalid** token fails the build loudly, but **no
 * credentials at all** makes `uploadSentryProguardMappingsRelease` succeed in silence having
 * uploaded nothing. That is the shape that actually happens — a CI runner whose secret was never
 * added — and it ships a minified build whose every crash reads `a.b.c`, with a green build
 * behind it saying nothing was wrong.
 *
 * So the credentials are checked before the upload runs rather than after it has quietly not
 * happened. `sentry-cli` reads its token from `SENTRY_AUTH_TOKEN` or `~/.sentryclirc`, whichever
 * it finds, so this checks for the same two and nothing else — one mechanism for a laptop and a
 * runner, the same rule the iOS phase and the web upload follow.
 *
 * **There is no way out, by rule:** a client build whose mapping cannot reach Sentry fails,
 * whatever the reason. `VINTO_ALLOW_UNSYMBOLICATED=1` used to waive this, and all it ever did
 * was get past the check: the upload ran anyway, and whether the build passed was sentry-cli's
 * call — on a runner it failed, on a laptop it passed because sentry-cli also finds a
 * `.sentryclirc` in the parents of a checkout under the home folder. CI's release bundle
 * uploads with the real token instead of being excused.
 */
private val sentryAuthToken = providers.environmentVariable("SENTRY_AUTH_TOKEN")
private val sentryRcPresent = providers.systemProperty("user.home")
    .map { File(it, ".sentryclirc").isFile }
    .orElse(false)

tasks.matching { it.name.startsWith("uploadSentryProguardMappings") }.configureEach {
    // Read here, at configuration time, so the task action closes over a boolean and not over
    // this script — the configuration cache cannot serialize a reference to a build script, and
    // capturing one turns this guard into a build failure of its own.
    val haveCredentials = sentryAuthToken.orNull?.isNotBlank() == true || sentryRcPresent.get()

    doFirst {
        check(haveCredentials) {
            "No SENTRY_AUTH_TOKEN and no ~/.sentryclirc, so the R8 mapping for this release would " +
                "not reach Sentry and every crash in it would read as `a.b.c`. Set one of them."
        }
    }
}

/**
 * A release with no Sentry DSN does not get built either.
 *
 * The DSN is compiled into `composeApp`, and it is never committed (`composeApp/build.gradle.kts`,
 * kirunak bug vinto/sentry-dsn-key-gone): it comes from `vinto.sentryDsn` in local.properties or
 * `VINTO_SENTRY_DSN`. `composeApp` is one variant for every build type, so the refusal is wired
 * here, to the `release` build type that reaches Play. `preReleaseBuild` is the first task of the
 * variant, so a refused bundle stops before R8; the two entry points are named as well, in case an
 * AGP update renames it. `debug` and `capture` build with none.
 */
tasks.matching { it.name in setOf("preReleaseBuild", "assembleRelease", "bundleRelease") }.configureEach {
    dependsOn(":composeApp:checkReleaseSentryDsn")
}
