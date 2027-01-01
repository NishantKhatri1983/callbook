# Diagnostics first

For a paired installation, use `python -I tools/recorder.py status`, `logs` or `diagnostics` for routine diagnosis. Use the authorized device serial with `--serial` when needed. Check [DIAGNOSTICS.md](DIAGNOSTICS.md) for scope. Keep diagnostic data private. Avoid opening the installed app for routine troubleshooting. Use isolated tests for UI work and the device UI only when requested or essential.

# Release convention

For every new public Callbook version, publish the signed release APK and its SHA-256 file together on GitHub Releases. Follow RELEASING.md and verify the public downloads. Do not publish QA builds or personal data. Use the original signing identity kept outside the repository. Never include secrets, private call details, personal commit email addresses or device identifiers in source, notes or artifacts.
