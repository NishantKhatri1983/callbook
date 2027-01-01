# Testing Callbook

Run instrumentation on a dedicated, idle test device with synthetic data only. The QA build is debuggable and uses the same package name as the release. Keep credentials, private recordings and live cloud processing off the test device.

## Run the offline checks

1. Build with `powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\build.ps1 -TestBuild`.
2. Install `out/qa/Callbook.apk` on a compatible device with both calling apps installed. Use the [activation instructions](README.md#build-and-install) to start the matching phone-side process.
3. Allow notifications, keep the default source and microphone settings, leave live uploads off and ensure no call is active.
4. Run `adb shell am instrument -w local.teamsnote/.Check`. Inspect the individual results for failures. The success code is `-1`.
5. Use the normal release build for daily use. After replacing a build, restart the audio process from the installed APK.

## Coverage

The harness checks the Android app and recorder handshake, supported package identification, idle detection, simulated recording lifecycle, notification actions, microphone muting, channel buffering, local credential encryption, response parsing, stereo compression, duration, playback, seeking, channel extraction and interrupted recording recovery.

A synthetic lifecycle test cannot establish whether a specific headset, app version or Android build will supply both audio streams. Test each selected calling app with permission. Check both tracks, speaker routing, the local mute button, notification visibility, automatic stop and rearming. A signal peak alone does not establish intelligibility.

Cloud sign-in, paid transcription, model availability, long meetings, overnight reliability, interruptions and recovery after a reboot need separate validation. Do not use private meeting data as a public test fixture.

## Turn ordering regression

The QA APK includes a standalone Android test runner. It uses synthetic stereo tones, real AAC encoding and decoding, and a stub transcription callback. It tests saved and live delivery, a short reply, overlap, section timing, a failed request, checkpoint recovery and preservation of the old text. It requires no API credentials. It does not measure speech recognition quality.

After building the test APK, run the following from PowerShell with one authorized device connected.

```powershell
$dir=(adb shell mktemp -d /data/local/tmp/cbturn.XXXXXX).Trim()
if ($dir -notmatch '^/data/local/tmp/cbturn[.][a-zA-Z0-9]{6}$') { throw 'Test directory missing' }
try {
    adb push out/qa/Callbook.apk "$dir/check.apk"
    adb shell "chmod 444 $dir/check.apk && CLASSPATH=$dir/check.apk app_process /system/bin local.teamsnote.TurnCheck $dir"
    if ($LASTEXITCODE) { throw 'Turn tests failed' }
} finally {
    adb shell rm -f "$dir/check.apk"
    adb shell rmdir "$dir"
}
```

Additional checks cover a partial set of stale audio files, gaps in the sequence, invalid word times, overlapping channel responses, continuous signals, Hindi and English multipart fields, and previous transcript recovery. The four-section test identifies audio by tone frequency independently of submission order. Confirm that all four markers appear at their original positions and the last one appears last. The word timing test uses simulated responses. Verify recognition quality and tap-to-play on a consenting test call separately.

## Continuous speech and review

Run the standalone test above again with the class name local.teamsnote.ContextCheck in place of local.teamsnote.TurnCheck. It checks draft-only and automatic finalization, original and proposed versions, blocked numeric and speaker changes, per-track retry checkpoints, late speech, silent channels and a repeated phrase across a long recording boundary.

On an idle test device, check the version picker, export and timestamp links. With a permitted test recording, compare the original audio with both drafts and final results, particularly at overlaps. Try a correction and inspect the original, approved version and subsequent analysis. Confirm that automatic reprocessing and correction suggestions are off on a fresh install. Stub responses cannot validate cloud access or transcription accuracy.

## Sharing

The instrumentation harness checks a generated M4A, its display name, size, MIME type, read-only URI grant and invalid path rejection. With a synthetic saved call, verify the three shortcuts appear only for available audio handlers. Check cancellation and More apps. Use a separate offline test receiver to check read access to the selected M4A and rejection of writes and unrelated URIs. Never send private calls as test attachments.

## Listener recovery

On a fresh, idle test profile with notifications granted, both apps accessible and no live uploads, activate the bundled launcher and run `adb shell am instrument -w -r -e recovery true local.teamsnote/.Check`. This temporarily disconnects the test service, checks the delayed warning, restores the link, checks sticky notification actions, interrupts the service, verifies mute and stop decisions, then disarms and verifies recovery stays off.

On an isolated test package, also interrupt just its audio child while idle. Check for a single replacement child and automatic reconnection. Launching the activation command twice must leave only one audio process. Confirm that stopping the entire session produces an offline warning, that restarting the launcher clears it, and that Android Stop requires a fresh Arm action. Never interrupt a production call.

## Playback changes and recorder health

For the events test, build a disposable test package with both entries of Engine.APPS pointing to the test package itself. Keep both package and provider authorities separate from production. Start its bundled audio launcher and run the instrumentation with the extra "-e events true". The runner checks the supervisor, callback registration, idle interval and time to detect a silent voice-usage stream. It declines capture before opening a microphone. This checks delivery on the test route only.

The recovery suite also exercises job registration and cancellation, stale responses, link reset, history limits, downtime and tile status. During the test, use Android JobScheduler to run job 702 on the disposable package and verify that it is gone after Disarm. The regular suite covers the recording tile state. On a device, add the tile from Recorder health and check that it opens diagnostics. Confirm the first scheduled check after an idle period.

For power testing, compare equivalent unplugged periods with similar network, screen use and call activity over 24–48 hours. Include shell activity when interpreting Android power attribution. Do not infer a daily battery percentage from the fallback interval. Test real consenting calls with the screen locked and a Bluetooth headset separately.

## Paired recovery

Use matching signed releases and an authorized test phone. Verify that Manual is the default, the provider checks signatures and a narrower test package cannot request activation. With an idle phone and Automatic enabled, interrupt only the authorized test audio session and confirm a new supervisor, engine and Armed handshake. Check that no remote port was opened. Test unavailable Wi-Fi, a revoked pairing, Android Stop, Disarm and a reboot separately on a device where interruptions are permitted. Do not reboot a working phone during a call.

## Diagnostics

Run the portable report, clock and privacy checks from the repository root.

~~~powershell
New-Item -ItemType Directory -Force out\diag | Out-Null
javac -encoding UTF-8 --release 11 -d out\diag src\Diagnostics.java tests\DiagnosticsCheck.java
java -cp out\diag local.teamsnote.DiagnosticsCheck
~~~

For the separate diagnostics instrumentation, verify the disposable package name below is unused before installing. This package uses a different identity and never starts the capture engine.

~~~powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File tests\build-diagnostics.ps1
adb install out\diagnostics-qa\out\qa\Callbook.apk
adb shell am instrument -w -e diagnostics true local.callbook.diagnosticsqa/.Check
adb uninstall local.callbook.diagnosticsqa
~~~

Check that each assertion passes and the instrumentation result is -1. On the signed app, inspect Recorder health while armed, confirm Wi-Fi and mobile route changes during an authorized network switch, and review a report before cancelling the chooser. Verify the history stays unchanged after Disarm while network status changes. Never send a real report as a test.

## 1.11 reliability checks

Run the isolated diagnostics build above with the offline API 33 TinyDroid plan in tests/health-plan.json. It uses test-only view IDs for assertions across six background and foreground cycles. Verify Library, Settings and Recorder health, inspect the comparison alerts, and keep network, audio output and capture off.

The isolated instrumented suite also exercises socket closure during long idle waits, callback coalescing, an active read timeout under a bounded wake lock, Stop and Mute at the grace boundary for each source, network edge coalescing, watchdog replacement, synthetic AAC seeking and read-only sharing. Check awake and elapsed timeout measurements separately. The suite does not start a shell engine, use a real call or send audio.

On a dedicated test profile, also verify that losing the listener while idle allows one replacement capture, notification revocation during a call stops recording, and an unsuccessful recovery followed by a connectivity change schedules one eligible retry. Check explicit Disarm, manual recovery and failure backoff. Test a short call immediately after reconnect. Use consenting participants only. During a long playback session, background and return via share and export. Check the paused position, speed and scroll offset. Change recordings and verify that the old position is discarded.

## 1.13 reader and banking checks

Run the isolated health plan on API 33. It also exercises the banking warning, cancellation, return to the disarmed health view and a check without enabling recording. The diagnostics instrumentation validates redaction, bounded structured logs, status separation and rejected inputs.

To test transport on an authorized physical device, pair the separate diagnostics package using the documented pair command with `--qa` before enrolling production. Keep any production reader off during this isolated test to avoid a port conflict. Run `adb -s <serial> shell am instrument -w -e reader true local.callbook.diagnosticsqa/.Check`. While it waits, run `python -I tools/recorder.py verify --qa`. Verify anonymous denial, pin mismatch, invalid route, the three read operations, revocation and closed listener. The fixture uses a synthetic listener without audio access. Remove the isolated package. Repeat verify without the QA flag after enrolling the release with consent.

## 1.12 health and independence checks

Use the isolated diagnostics package and health plan above. The portable suite covers readiness, USB debugging and mobile routes. Instrumentation serializes each status combination with Android Parcel, checks the withdrawal message and minute interval, and verifies test expiry, resets, recovery events and process ID redaction. The debug app cannot report through the production channel.

With consent on a signed installation, enable health sharing and compare the engine and preference fields with the Dev Mode receiver. Check renewal, stale expiry and withdrawal separately. A status-only report should carry no debugging port. Do not start remote ADB for this check.

Start an independence check while idle and Armed. Compare the most recent verified engine response with the Wi-Fi and debugging transitions. A missed status report is inconclusive. Verify actual recording separately with consenting participants. Keep the phone on an authorized connection during updates.

## 1.15 mobile access, pause and recovery

Run the policy checks without Android dependencies.

```powershell
New-Item -ItemType Directory -Force out\checks | Out-Null
javac --release 11 -encoding UTF-8 -d out\checks src\Diagnostics.java src\RecoveryPolicy.java src\AccessState.java tests\DiagnosticsCheck.java tests\RecoveryPolicyCheck.java tests\AccessCheck.java
java -cp out\checks local.teamsnote.DiagnosticsCheck
java -cp out\checks local.teamsnote.RecoveryPolicyCheck
java -cp out\checks local.teamsnote.AccessCheck
```

Build the mobile fixture with `powershell.exe -NoProfile -ExecutionPolicy Bypass -File tests\build-diagnostics.ps1 -Mobile`. Use `tests/mobile-plan.json` and `out/diagnostics-qa/out/qa/Mobile.apk` on TinyDroid API 33, offline with capture and host sound off. Synthetic provider replies exercise both orders, a mismatched UID, a busy response, a grant revoked before retry, renewed availability, handoff exclusion, handshake accounting and history clearing. The banking fixture also verifies duplicate Restore handling.

For a separate opt-in device test between calls, start a local session with Callbook recovery selected on trusted Wi-Fi. Confirm local access, switch Wi-Fi off, leave debugging settings unchanged and verify mobile status. An idle engine replacement must show a new engine identity, a ready handshake, a mobile counter increase and no Wi-Fi transition during the request. Restore Wi-Fi after the test. A network switch alone cannot establish successful engine replacement.

Build with `powershell.exe -NoProfile -ExecutionPolicy Bypass -File tests\build-diagnostics.ps1 -Banking`. Run the isolated `out/diagnostics-qa/out/qa/Banking.apk` on TinyDroid API 33, offline with capture and sound off, using `tests/banking-plan.json`. Then build without the switch and run `tests/health-plan.json` on `out/diagnostics-qa/out/qa/Callbook.apk`. The banking fixture drives the real UI, eligibility checks, timers and message dispatch with a synthetic listener, notification grant and provider results. It checks the signed-service input shape and rejects an untrusted UID. It cannot establish actual cross-package trust, switch changes or audio capture.

For paired device verification between calls, use a signed Dev Mode Tiles 2.9+ installation. Confirm opt-in status, test a fresh preflight, and get explicit permission before pausing. Check that retry requests stop during Pause, repeated readiness messages do not launch twice, and an offline Restore never claims Armed. Compare the two timing fields with the actual handshake. Check Disarm and repeat Pause during an in-flight request in isolation.
