# Callbook

Callbook is an experimental Android recorder and audio library for authorized Microsoft Teams and WhatsApp calls. It stores audio on the phone, keeps the local microphone and remote playback on separate channels, and offers optional transcription and meeting notes.

**Record only with permission from everyone involved and when workplace rules allow it.** Muting in a calling app may leave the local recording microphone active. Use **Mute here** in Callbook to silence the local track.

## What it does

- Watches for voice playback from the selected apps while armed. An eight-second grace period helps keep brief interruptions in one recording.
- Shows a recording timer, microphone control and stop action in an ongoing notification. Android controls whether it appears as a promoted Live Update.
- Saves stereo AAC in M4A files. Browse by source and date, seek with the waveform, change playback speed, and export or delete individual calls.
- Can import a 16 kHz stereo PCM16 WAV with a standard 44-byte header, or a plain text transcript.
- Offers API transcription, translation, meeting minutes and questions about a transcript. Recording works without signing in.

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

Open **Callbook → Settings**, select the calling apps, allow notifications and choose **Arm recorder**. Check for **Armed**. If the app reports **Audio access offline**, restore access from an authorized Android shell with `sh /data/local/tmp/callbook-start.sh`. An ordinary terminal app does not have the required privileges.

Tap **Stop recording** to skip the rest of a call or **Disarm** to stop monitoring. Voice playback can include ringback and may begin before a call is answered. After playback ends, wait for the saved notification.

## Optional AI features

| Feature | Connection |
| --- | --- |
| File or incremental transcription | OpenAI API key, billed separately |
| Minutes, English translation and Q&A | ChatGPT plan or OpenAI API key |
| Transcript import and playback | Offline |

**Separate Me and Remote** is on by default. Callbook detects speech independently on the two audio tracks, then sorts the turns by their start times. Each line shows an approximate time and a microphone or playback label. The overlap marker means the other track was still active when this turn started. Labels cannot distinguish individuals on the remote side. Noise, echo and quiet or very short replies can affect detection. Continuous speech may split at a section boundary.

Choose **Settings → Speech to text → Spoken language** for live calls. Saved calls have a separate language picker before confirmation. When the default is Automatic and the existing transcript contains Devanagari, the picker suggests Hindi + English. This does not change your default. Only `gpt-transcribe` accepts both hints together. The other listed models use Hindi for that choice.

With separate tracks enabled, GPT transcription uses a paid request per detected clip, splitting long spans near a low-energy point. This can increase request count and split a word. The optional legacy `whisper-1` model instead uses word times from each active track in a section and merges them by start time. It sends up to two paid requests per section. Availability depends on your account and [OpenAI model support](https://developers.openai.com/api/docs/guides/speech-to-text). Switch off separate tracks for combined audio without speaker labels.

Tap a linked timestamp in a saved transcript to play from just before that point. Playback is local and does not request a new transcript.

**Live API transcription** is off by default. If enabled, processing begins after each 32-second section closes and after the final partial section. Network and Android scheduling add latency. Previously queued tasks keep the request grouping they started with.

To update an old transcript, enable separate tracks, open the call and select **Transcript → Re-transcribe in call order**. This sends the audio for paid processing again. The app rebuilds sections from the complete saved recording. After successful replacement, **Export previous transcript** lets you save the previous version. Only one previous version is kept. Regenerate any older notes or translation as needed.

Choose the analysis account, model and supported reasoning effort in Settings. ChatGPT sign-in uses the system browser and a temporary on-device loopback callback. Plan access is limited to eligible text requests here. See [ChatGPT plan limits](https://developers.openai.com/siwc/token-sharing-open-source/preview-limitations) and [file transcription](https://developers.openai.com/api/docs/guides/speech-to-text).

## Privacy and testing

Audio and notes are held in app-private storage. Transcription and analysis send selected content to the chosen service. Credentials are encrypted with Android Keystore. Cloud processing may create temporary audio sections on the device. Exported files and original imports are independent copies. Save anything you need before uninstalling.

See [Testing](QA.md) for the synthetic checks, coverage and limitations. Do not post real recordings, call metadata, credentials, screenshots of private conversations or raw logs in issues.
