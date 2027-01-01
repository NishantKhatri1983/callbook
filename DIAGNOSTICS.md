# Callbook 1.15 diagnostics

Use the read-only API for routine troubleshooting. No UI automation or screenshots are required. The phone keeps recording independently of the computer.

## Read from a paired Windows computer

Run from the repository in PowerShell with Python 3.10 or newer.

```powershell
python -I tools\recorder.py status
python -I tools\recorder.py logs
python -I tools\recorder.py diagnostics
```

| Request | JSON response |
| --- | --- |
| GET /v1/status | Generation time, app and SDK versions, requested monitoring, readiness, engine and supervisor IDs, age, heartbeat, connection counters, checked apps, recovery configuration and result, network, debugging settings, battery, storage and background job state |
| GET /v1/logs | Up to 120 new-to-old recorder events plus up to 120 events in the last independence check. Times and gaps use milliseconds. |
| GET /v1/diagnostics | Both views plus app PSS and the last eight available process exit records, reduced to timestamps, numeric codes and memory |

Use `ready` and `state` for recording availability. `requested` records intent. An active engine can have limited recovery. A clear `routeObstacle` means the prerequisites appear available, never that an ADB port was verified. `currentGapMs` is separate from `closedGapsMs`. The remote reader can see that a recording is active. It has no access to call identities, audio, transcripts, Android logcat, application keys, network addresses, prompts, free-text error strings or shell commands. Access and exit times are sensitive. Keep reports private.

## Local reads and enrollment

Authorized Android shell access also supports the three views via the DUMP-protected provider. Pass the explicit serial to the same command. This works while disarmed. Do not infer a dead engine from a failed remote request.

```powershell
adb devices -l
python -I tools\recorder.py diagnostics --serial <authorized-serial>
python -I tools\recorder.py pair --serial <authorized-serial> --phone <phone-tailscale-ipv4>
python -I tools\recorder.py verify
```

Pairing requires the Tailscale CLI and Python cryptography package on Windows. Verify the device identity and its Tailscale address first. The local pairing method registers the two addresses and client certificate fingerprint, then returns the Android Keystore certificate fingerprint. Only a trusted, authorized Android shell can enroll. Never authorize an untrusted debugging computer. The phone refuses a different reader until you revoke the original.

The listener is off until paired. It runs inside the existing monitoring service on the enrolled VPN IPv4 address only, TCP 43793, with a single peer address and mutually pinned TLS 1.3 certificates. No new laptop service, port forwarding, periodic uploads or remote ADB session. A trusted Tailscale connection with peer access is required. A closed app service, VPN loss, device sleep, expired certificates or a changed address can make the API unavailable. Disarm closes the listener. Re-arming restores it. Use **Settings → Recorder health → Private diagnostics → Revoke computer access** to remove the pairing. The separate Dev Mode sharing preference remains independent.

The client stores its identity in `%LOCALAPPDATA%\CallbookReader` under an account-only NTFS ACL. It also encrypts the key with a DPAPI-protected password when Windows permits. A permission-denied warning means the key relies on filesystem permissions alone. Processes running as the same Windows user can use this identity. Keep the folder private. To rotate credentials, revoke on the phone first, retire the old local identity securely, and repeat enrollment. The client certificate lasts two years and the phone certificate five. Re-enrollment after phone key replacement requires explicit review of the old pin.

## Mobile recovery

Both read-only transports include these additive fields in status and diagnostics. Reading them does not initiate a connection check or a recovery.

| Field | Meaning |
| --- | --- |
| `recoveryTransport` | `LOCAL_SESSION` means Dev Mode recently confirmed a local grant for Callbook. `WIFI_VERIFIED` indicates recent Wi-Fi evidence. `WIFI_UNVERIFIED`, `UNAVAILABLE` and `UNKNOWN` indicate weaker or absent evidence. |
| `mobileRecoveryAvailable` | True with a recent signed local grant while monitoring with Automatic enabled, including before leaving Wi-Fi. The provider rechecks permission for each action. |
| `accessCheckAgeMs` | Age of the last valid pair of provider replies, or null if unavailable or at least 75 seconds old. |
| `mobileSessionRemainingMs` | Null on Dev Mode 3.4 and 3.5. Both timed and automatic local access use the same reply. Only Dev Mode can display the selected mode and any deadline. |
| `mobileRecoveryAttempts` | Requests sent with Wi-Fi disconnected and cellular data as the observed route. Includes retries. |
| `mobileRecoverySuccesses` | Requests followed by a live engine handshake with no observed route interruption. A provider launch acknowledgment alone never counts. |
| `lastMobileRecoveryMs` | Elapsed milliseconds from the most recent successful mobile request to verification, or null. |
| `lastMobileRecoveryFailure` | Last mobile issue as a fixed event code, or null. A later success retains the earlier issue until history is cleared. |

Callbook samples Dev Mode's 501 and 503 replies for operation 1. It checks the pinned provider, reply UID, version, shape and allowed values, and discards incomplete checks. It uses existing listener, health and network events without a new wakeup alarm. The provider can refresh an eligible worker on an ordinary request. Fast retries away from Wi-Fi require a fresh local grant. A confirmed banking pause cancels in-flight checks and retries. Repeated Restore signals within two seconds are coalesced unless a new Pause intervenes.

The phone may hide the underlying network or delay callbacks. The counters measure observed readiness after a request. They cannot identify the radio generation, prove which process restarted the engine or verify recorded sound.

## Banking interruptions

Version 1.14 adds `bankingPaused`, `restoring`, `saving`, `restoreToReadyMs` and `bridgeToReadyMs` to status. The last two are elapsed milliseconds from receiving the Restore and verified-access notices respectively to the next engine handshake. A missing measurement is null. These values exclude any time before the corresponding notice arrives. They can be unavailable after process death, manual cancellation or a lost notice. A new Pause clears the previous measurements. The current and total gap fields still include intentional pauses.

The signed 2.9+ provider can request a local recording-state check when health sharing is enabled. Only a recent, healthy idle listener with the selected apps available can confirm idle. A stopped listener, unconfirmed connection, disabled sharing or failed file save returns unknown. The phase is separate from the periodic engine and recovery-preference report. A verified-access notice is advisory. Automatic recovery still requires the existing armed preference, permissions and a usable route. A confirmed banking pause cancels pending retries. After a process restart the next recovery request can confirm the provider's hold again.

**Before banking** explains the interruption risk and opens the verified Dev Mode launcher only on confirmation. Callbook never changes debugging switches. **Restore after banking** checks readiness, retries enabled recovery and offers Dev Mode when prerequisites are missing. Disarm remains authoritative. The persistent notification shows elapsed outage time and current obstacles, subject to Android notification presentation.

On the tested phone, turning off Wireless debugging with USB debugging off killed the audio connection. Turning it back on over mobile data did not yield a usable port. Recovery followed the return of trusted Wi-Fi. The diagnostics channel cannot create privileged audio access.

Android limits [playback capture](https://developer.android.com/media/platform/av-capture) and [voice-call capture](https://developer.android.com/media/platform/sharing-audio-input). The [OPPO call recording instructions](https://support.oppo.com/in/answer/?aid=neu7445) describe supported dialers. No supported replacement for both headset audio channels in Teams and WhatsApp was verified.
