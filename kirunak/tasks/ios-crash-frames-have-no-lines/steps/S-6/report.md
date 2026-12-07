# S-6: the deliberate reports on the iPhone

## The owner's yes

- Install: "Yes but only if it will not affect my vocab if uninstalled" (2026-12-07). Nothing was uninstalled.
  The install upgraded Vinto in place and kept its data, and Vinto shares no data with another app.
- Register the iPhone: "Yes, register it". Then "Unlocked, go".
- The iPhone is this Mac's paired iPhone 18 Pro, 00008160-0011381420E14036. It is not in gulnya's
  `tools/devices.json`, so there was nothing to claim.

## The install

- The first run failed. The development export's profile (d9236cf0, from 2026-09-24) lists two devices, and this
  iPhone is not one of them: "This provisioning profile cannot be installed on this device" (0xe8008012).
- The script did not stop on that failure. Its `-vintoProof` launches failed in devicectl's own argument parsing,
  because an app's arguments go after `--`. Its two plain launches opened the App Store Vinto. All of this is in
  `evidence/S-6-device.txt`, above its second run.
- Re-exporting with `-allowProvisioningDeviceRegistration`, and then a Debug build for the device, reused the
  cached profile. The iPhone turned out to be in the account already, through the ad hoc profile 78182348
  ("iOS Team Ad Hoc Provisioning Profile: app.kupalinka.vinto", created 2026-11-25), which lists it.
- So the proof archive from S-4 (build 899, proof commit 7c4ca740) was exported again with method `release-testing`.
  That is an ad hoc, Release-signed export. The script checks that the profile lists the iPhone, installs, and stops
  if the install fails.
- Second run: installed at 07:10:54Z. `device info apps` shows Vinto 1.5 (899).

## The launches (second run, UTC, each "Launched application")

| Trigger | Launched | What it is |
|---|---|---|
| trouble | 07:10:58 | a handled TableTrouble, 5 s after the first frame |
| uncaught | 07:11:24 | an uncaught Kotlin exception, 5 s after the first frame |
| plain | 07:11:45 | sends the queued crash |
| swift-early | 07:12:27 | a Swift trap in `iOSApp.init`, before Kotlin's half (E-3, E-4) |
| plain | 07:12:38 | sends the queued crash (E-6) |

Terminated at 07:13:19.

## Read back from the phone (reads only)

- The system logged two Vinto crashes: `Vinto-2026-12-07-071131.ips` (uncaught) and `Vinto-2026-12-07-071229.ips`
  (swift-early). Both triggers fired.
- sentry-cocoa started on the phone: `io.sentry/<hash>/` holds its state, last written at 07:12. Its `envelopes`
  queue and `SentryCrash/Vinto/Reports` are empty, so it sent what it wrote.

## What Sentry shows: nothing arrived

- `echo-xl/vinto` (project id 4510118789251072, the DSN's) has no event from the last two hours. Its outcome stats
  for six hours show nothing accepted, filtered, rate-limited or invalid. Over 30 days it holds two Worker errors
  (2026-11-30) and two transactions (2026-11-07, 2026-11-13). Nothing has come from a phone.
- The cause: the DSN compiled into every Vinto build (`DEFAULT_SENTRY_DSN` in `composeApp/build.gradle.kts`,
  unchanged since 52dcc206, 2026-08-31) names a public key that is no longer in the project. The project's only key,
  "Glowing Magpie", was created on 2026-11-30 at 09:24Z, and no key of the vinto, kupalinka or asilak project matches
  the build's. Sentry turns away a report sent with a removed key and counts nothing for it.
- No session on this Mac changed the key. Neither the transcripts from 2026-11-30 nor the kirunak records mention it.

So the phone's side of AC-5 is done, but no report reached Sentry, and AC-6 and AC-7 cannot be read until the
build carries a live key. That is a fault in every Vinto client since 2026-11-30, not in this task's work. Which key
to put in public source is the owner's decision.
