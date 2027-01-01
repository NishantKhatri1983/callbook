# Callbook

See [private diagnostics and recovery](DIAGNOSTICS.md) for the v1.15 read-only API, supported event logs, limits and revocation.

Callbook is an experimental Android recorder and audio library for authorized Microsoft Teams and WhatsApp calls. It stores audio on the phone, keeps the local microphone and remote playback on separate channels, and offers optional transcription and meeting notes.

**Record only with permission from everyone involved and when workplace rules allow it.** Muting in a calling app may leave the local recording microphone active. Use **Mute here** in Callbook to silence the local track.

## What it does

- Watches for voice playback from the selected apps while armed. An eight-second grace period helps keep brief interruptions in one recording.
- Shows a recording timer, microphone control and stop action in an ongoing notification. Android controls whether it appears as a promoted Live Update.
- Saves stereo AAC in M4A files. Browse by source and date, seek with the waveform, change playback speed, and export or delete individual calls.
- Can import a 16 kHz stereo PCM16 WAV with a standard 44-byte header, or a plain text transcript.
- Offers API transcription, translation, meeting minutes and questions about a transcript. Recording works without signing in.

## Share a saved recording

Open a saved call and tap **Share recording** below the player. Choose Gmail, WhatsApp or ChatGPT when installed and available, or **More apps** for the Android share sheet. The destination receives temporary read access to the complete M4A. No export step is required. The attachment excludes transcripts, notes and account details. Once you choose an app, it can copy the audio. Check permissions and the intended destination first. Attachment limits and processing depend on the receiving app.

## Install a release

Download the signed APK and matching SHA-256 checksum from [GitHub Releases](../../releases/latest). Verify the download before installing it. The APK contains no account, API key or recordings. Follow the activation instructions below after installing it. To build and publish a new version with the original signing identity, see [Releasing](RELEASING.md).

## Device requirements

The UI targets Android 16 and has a minimum SDK of 33. The recording engine uses Android shell privileges and non-public audio APIs. **Installing the APK alone does not grant call audio access.** Device firmware, profile policy and OS updates can prevent recording. The current engine targets the primary Android user and the standard Teams and WhatsApp packages. Managed profiles and other package variants are outside the tested scope.

The engine and UI run on the same phone. Once activated, recording needs no desktop server or network connection. An app update attempts to resume monitoring if it was previously armed. Restart the engine after a reboot or if Android stops the shell process. Test with a consenting participant on your device before relying on it.

## Build and install

Use Windows PowerShell with JDK 25 on PATH, Android SDK Platform 36, Build Tools 36.0.0 and Platform Tools. Set `ANDROID_HOME` to the SDK root. From a fresh checkout run

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\build.ps1
```

The script creates a local signing key and password file on the first build and verifies the signed APK. Protect both files and keep them together for future updates. Never commit them. Installing an update over an existing build requires the same key.

With one authorized test device connected, install the app and start its phone-side process.

```powershell
adb install --user 0 -r .\out\release\Callbook.apk
adb push .\activate.sh /data/local/tmp/callbook-start.sh
adb shell sh /data/local/tmp/callbook-start.sh
```

Open **Callbook → Settings**, select the calling apps, allow notifications and choose **Arm recorder**. Check for **Armed**. If the app reports **Recording unavailable**, restore access from an authorized Android shell with `sh /data/local/tmp/callbook-start.sh`. An ordinary terminal app does not have the required privileges.

When you leave a recording to share or export it, Callbook releases the hidden player. Returning to the same screen restores the position, speed and scroll offset and leaves playback paused. This temporary state lasts for the activity lifetime. Opening another recording starts fresh.

### Recorder health and Quick Settings

Open **Settings → Recorder health → Add tile** and accept the Android prompt, or add Callbook using Quick Settings → Edit. The tile checks the listener, recent audio responses and selected apps while Android is listening for updates. Tap to open diagnostics. **Armed** means the engine completed a playback query and can see all selected apps. **Limited** means some selected apps are unavailable. Neither status guarantees intelligible audio on a particular route.

The health page shows the listener uptime, last engine response, supervisor status, scheduled check time, alert availability, recent interruptions, recoveries and estimated downtime. Callbook keeps up to 120 recent events. Clearing history also resets past outage totals and recovery counts. An ongoing interruption continues to be timed. Phone charge is device-wide. Use **Android app info** to inspect system battery usage. The separately authorized engine may be accounted for under the shell user.

While armed, the engine listens for playback changes and for the listener socket closing. It checks every 2.5 seconds during the first ten seconds of a connection, then uses a 30-second fallback while idle. A missed callback can mean missing a short call between checks. If callback registration fails it uses 350 ms polling. These waits do not hold an idle wake lock. A new authenticated connection interrupts the old socket and waits for the old capture to release its audio resources.

Stop and Mute survive a reconnect during the same call. After observing idle, the engine checks at the eight-second grace deadline. The listener also checks the elapsed gap before answering a new call. An unknown gap during a disconnect alone never clears the controls. During recording, Callbook checks notification access and selected apps on incoming packets about once per second. A stalled active read times out after 6.5 seconds.

A separate persisted Android job requests a check every 15 minutes without a network requirement. Callbook replaces an older non-persisted job when scheduling. Android can delay jobs. **Check now** runs the same checks on demand. The job can restore a missing listener when Android permits it, reset a stalled socket or warn about a lost session. Disarming cancels it.

### Recording and recovery on mobile data

- **Armed** means the listener has a working audio connection and sees the selected apps. **Recovery limited** means the supervisor, provider, or normal local recovery route is unavailable or uncertain. A live engine can keep recording on mobile data. The automatic recovery preference alone never proves that a restart will succeed.
- **Recording unavailable** means Callbook cannot currently confirm recording readiness. Calls can be missed. The persistent notification changes as soon as the connection drops. A separate alert follows for longer outages.
- **Settings → Recorder health → Start 5-minute check** starts a local observation between calls. Leave the phone on its normal route or change networks, then return to see the latest checkpoints. A fresh engine packet after a transition triggers a readiness check. Changing debugging settings can interrupt recording. The check never changes switches or starts a call, and an unconfirmed interval is not proof of successful capture.
- The latest check is retained locally with up to 120 entries. **End check**, Disarm or the five-minute limit ends observation. Android can defer updates during sleep. Starting a new check replaces the previous one. Clear history also erases the check. A compatible engine reports process IDs and uptime locally. IDs are omitted from exported diagnostics.

### Optional Dev Mode health sharing

In **Settings → Recorder health**, choose **Share health with Dev Mode** and review the confirmation. This is off by default and separate from Automatic recovery. It requires the signed Dev Mode 2.7 receiver. While monitoring, the phone sends only the audio engine state and the automatic recovery preference to that receiver on changes and roughly once per minute. There is no additional wake lock or alarm. A delayed or lost refresh can result in Unknown after 90 seconds. Stop sharing or Disarm withdraws the status. Disarming preserves your sharing preference for the next arm.

Dev Mode can forward those two values if its own reporting and app-health options are enabled. This channel carries no call activity, recordings, contacts, process IDs, credentials, remote commands or port numbers. An enabled recovery preference is not confirmation of usable debugging access. A notebook or desktop is never needed for recording.

### Share diagnostics

Open **Settings → Recorder health → Share diagnostics**. Review the exact text, then select **Choose app** or **Cancel**. No laptop, login, or debugging connection is required to read or share a report.

While armed, Callbook observes Wi-Fi connections, the default network and USB and Wireless debugging switches where Android exposes them. Events include changes to the audio connection, watchdog interventions, Dev Mode Tiles requests and results, and the time until the engine responds again. A launcher result alone does not establish recovery. Observations start when the listener runs. Events during process death may be missing, and downtime is estimated. A VPN can obscure the underlying network. Mobile data does not identify the radio generation. The debugging switch cannot verify pairing or port availability.

The report contains local timestamps, fixed event descriptions, current monitoring and connectivity status, recovery mode and downtime counters. An on-demand snapshot includes the app process age, cumulative CPU time and current proportional memory (PSS), plus listener connection and idle packet counts. These exclude the separate shell engine. Compare snapshots from the same process to measure CPU time over an interval. Idle packets do not count device wakeups. The charge level represents the whole phone. Earlier versions' free-text entries stay on the phone. Reports exclude recordings, contacts, transcripts, network names, addresses, tokens and API keys. Sharing the detailed report always requires manual review. The two optional health fields are controlled separately. Choose a trusted recipient because event times can reveal usage patterns.

### Optional Dev Mode Tiles recovery

### Mobile recovery in 1.15

**Armed** describes the recorder right now. The line under it describes how Callbook could restart a stopped engine. **Recovery limited** means the running engine can still work, but a future restart may need your help. **Recording unavailable** means calls can be missed.

1. On trusted Wi-Fi, between calls, enable **Automatic** recovery in Callbook. Open **Dev Mode → Connect**.
2. In Dev Mode 3.5 or later choose **Set up automatic service → Callbook · Audio recovery → Enable** for remembered access with no fixed timeout. For temporary access choose **Local session**, set the duration first, then select Callbook recovery. Wait for the service to reply. Leave Developer options and Wireless debugging enabled.
3. Open **Recorder health → Check now**. Look for **Armed · local session** while on Wi-Fi or **Armed · mobile recovery** when using mobile data. A VPN can obscure the network type.

Callbook checks its own local access using the signed Dev Mode 3.2+ provider. Local access is optional. It can help restart the audio engine even after leaving Wi-Fi. A mobile connection alone cannot grant access. Dev Mode 3.4 and 3.5 report availability without a deadline or session type. Check any timer there. Callbook drops stale evidence after 75 seconds and rechecks access on network changes and before fast mobile retries. It never starts or extends a session. Expiry, banking Pause or a reboot can require a return to trusted Wi-Fi.

### Banking Pause

With signed Dev Mode Tiles 2.9+ and **Share health with Dev Mode** enabled, a local check can tell Dev Mode whether a recording is active, saving, idle or unconfirmed. This only answers an on-device query. The two periodic health fields are unchanged. Wait for the file to finish saving before confirming Pause. Debugging stays on until you actually pause it. An immediate Pause can interrupt a call. Calls made while audio access is unavailable cannot be reconstructed later.

With **Automatic** enabled, a confirmed Pause stops pending launcher requests and shows **Paused for banking**. After you choose **Restore debugging** in Dev Mode, **Restoring audio access** means Callbook is checking. Wait for **Armed**. The signed provider can signal verified access on trusted Wi-Fi to skip the ordinary cooldown. It cannot arm a disarmed recorder. Callbook never changes debugging settings.

On eligible Wi-Fi or with confirmed local access, a busy provider gets up to three short retries after 2, 5 and 10 seconds. The normal backoff below applies after that budget or to other failures. Older providers cannot explicitly distinguish an intentional pause from an outage.

Choose **Settings → Recovery provider → Automatic → Enable** on the signed release to use Dev Mode Tiles 1.9 or later. First verify Local ADB inside Dev Mode Tiles using Android Wireless debugging on trusted Wi-Fi. Manual is the default. Choosing **Manual** cancels provider retries and leaves the standalone launcher available.

When armed and the audio engine disappears, Callbook gives the existing supervisor a chance to recover, then asks the verified provider to start the installed Callbook audio launcher. No command text, recording or credential is passed between apps. Both apps check signing identities. The provider uses its own saved pairing on the phone and closes the connection. A successful launch must still produce a recorder handshake. Open **Recorder health → Check now** to retry after restoring connectivity. Failed automatic requests back off for approximately one, five and then fifteen minutes. If Wi-Fi or Wireless debugging returns during a request, Callbook remembers one pending retry, waits for connectivity to settle and rechecks availability before sending. A 15-second cooldown applies to these triggers. A verified connection or Disarm cancels the pending retry. A mobile route change can prompt one check for a separately authorized, active Dev Mode test. Only Dev Mode verifies access. Callbook cannot enable or extend that session. A route that disappears before dispatch does not increment the failure count.

Disarm cancels requests. After a reboot the app attempts recovery only if previously armed, Automatic is enabled and Android allows it. If the phone is locked after restarting, Wi-Fi or debugging is off, or pairing has expired, unlock the phone, check Wireless debugging and verify Local ADB. The provider does not enable debugging or start a remote session. Recovery on mobile data alone is not guaranteed. Standalone builds can always use the manual activation instructions.

### Listener recovery

While armed, Callbook tries to resume the visible listener when the phone audio process reconnects or the library reopens. **Disarm** clears the request. After using Android’s Stop control, open Callbook and arm it again. Notifications for **Recorder & live timer** must stay enabled.

- **Reconnecting audio** means call detection is temporarily unavailable. The phone-side launcher retries unexpected audio process exits after 2, 4, 8 and 16 seconds. A minute of stable operation resets the retry limit.
- If the interruption lasts about 15 seconds or more, Callbook posts a warning on the **Recorded calls** channel and keeps checking. When audio access returns, the warning clears automatically.
- If the warning persists, use **Restore audio access → Copy command** in the library and run it in an authorized Android shell on the phone. The command uses the launcher packaged in the installed APK. If LADB is installed, **Copy & open LADB** copies the command and opens the app. Review, paste and run it there yourself. Check for **Armed**.

The launcher is bound to the APK used for activation. An older running engine does not gain these retries by installing an update. Start a fresh session after updating, for example by rebooting and activating again. If Android ends the whole shell session or the phone restarts, use the optional paired provider or activate manually. A break in audio access can cause a missed or split recording. Missing audio cannot be recovered.

Tap **Stop recording** to skip the rest of a call or **Disarm** to stop monitoring. Voice playback can include ringback and may begin before a call is answered. After playback ends, wait for the saved notification.

## Optional AI features

| Feature | Connection |
| --- | --- |
| File or incremental transcription | OpenAI API key, billed separately |
| Correction suggestions, minutes, English translation and Q&A | ChatGPT plan or OpenAI API key |
| Transcript import and playback | Offline |

**Separate Me and Remote** is on by default. Callbook detects speech independently on the two audio tracks, then sorts the turns by their start times. Each line shows an approximate time and a microphone or playback label. The overlap marker means the other track was still active when this turn started. Labels cannot distinguish individuals on the remote side. Noise, echo and quiet or very short replies can affect detection. Continuous speech may split at a section boundary.

Choose **Settings → Speech to text → Spoken language** for live calls. Saved calls have a separate language picker before confirmation. When the default is Automatic and the existing transcript contains Devanagari, the picker suggests Hindi + English. This does not change your default. Only `gpt-transcribe` accepts both hints together. The other listed models use Hindi for that choice.

### Live drafts and final transcripts

With separate GPT tracks enabled, each active channel gets one paid request per section. Live drafts use 32-second sections and a final partial section. Longer context is available through **Create final transcript** or **Re-transcribe saved call**. For a short conversation the final pass submits the complete audio of each active channel. For longer recordings it processes roughly three minutes per channel at a time, overlapping adjacent windows by about four seconds. It removes matching repeated phrases at the boundary. Different wording can leave repetitions. **Raw tracks** retains the original window responses.

The phone detects speech activity and estimates phrase boundaries from duration, pauses and punctuation. Where available, matching word sequences from the live draft or a previous transcript provide additional timing clues. The final text comes from the fresh recognition. A tilde (~) flags uncertain placement. Even unmarked times are estimates. Tap a timestamp to check the audio. Crosstalk, noise, recognition omissions and fast exchanges can still shift words. A single remote track does not identify individual participants.

**Live API transcription** and **Finalize live drafts automatically** are separate opt-ins. Automatic finalization requires live transcription, separate tracks and a GPT speech model. It uploads audio again and incurs additional API usage. Live translation appears under English. Existing jobs keep the settings recorded when they started.

The optional legacy model whisper-1 uses word times from active channels in 32-second sections. Turn off separation for mixed audio without speaker labels. These modes support a manual saved pass. Check [model support](https://developers.openai.com/api/docs/guides/speech-to-text) before relying on a particular model.

### Review and export

Use the version selector on **Transcript** to inspect the draft, final wording, raw tracks, previous transcript or approved changes. **Export text** exports the selected version. New transcription keeps one previous original. Export approved edits before replacing a transcript.

**Suggest corrections** sends the transcript to the selected analysis account. You can opt in to automatic suggestions after final transcription. Review the proposed replacements, select individual edits and apply them. The app rejects changes to speaker prefixes, timestamps and digit strings. Check names, amounts and intent yourself. The original remains available. Future manual minutes, translations and questions use approved edits. Existing notes and live translations do not change automatically. Automatic minutes use the recognized transcript before manual approval.

Choose the analysis account, model and supported reasoning effort in Settings. ChatGPT sign-in uses the system browser and a temporary on-device loopback callback. Plan access is limited to eligible text requests here. See [ChatGPT plan limits](https://developers.openai.com/siwc/token-sharing-open-source/preview-limitations) and [file transcription](https://developers.openai.com/api/docs/guides/speech-to-text).

## Privacy and testing

Audio and notes are held in app-private storage. Transcription and analysis send selected content to the chosen service. Credentials are encrypted with Android Keystore. Cloud processing may create temporary audio sections on the device. Exported files and original imports are independent copies. Save anything you need before uninstalling.

See [Testing](QA.md) for the synthetic checks, coverage and limitations. Do not post real recordings, call metadata, credentials, screenshots of private conversations or raw logs in issues.
