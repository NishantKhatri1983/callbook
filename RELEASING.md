# Publishing Callbook

Every public version gets a GitHub release with a signed, non-debug APK and its SHA-256 checksum. Keep the signing key and password on the maintainer's machine. Never paste them into a workflow, issue, Git commit or release.

1. Bump both Android version fields. Use a numeric version name such as `1.1`. Run the release and test builds and follow [QA](QA.md).
2. Review the staged files, commit identity and release notes. Exclude call identifiers, personal data, credentials, APKs and local signing material from Git.
3. Configure the current clone once using `git config --local callbook.signingDirectory "<absolute path to local signing directory>"`. It must contain the original signing key and password file. Verify the remote and signed-in GitHub CLI account.
4. Commit and push the reviewed source to `origin/main`. Run `.\publish.ps1` to prepare and verify the signed release locally. Run `.\publish.ps1 -Publish -NotesFile <reviewed-notes-file>` to build, verify and publish the assets. The command refuses an unexpected certificate, a changed source revision or an existing tag.
5. Check the public release URL and compare the downloaded APK digest with the uploaded checksum. Keep old releases immutable.

The signing certificate's public SHA-256 fingerprint is pinned in the publisher. A local development key cannot publish official updates.
