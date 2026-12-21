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
