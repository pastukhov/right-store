# Right Store releases

Run `python3 tools/release-branch.py` on a committed feature branch to open or reuse a PR. GitHub enables auto-merge for ready internal PRs. Protection on main requires CI, CodeQL and resolved discussions.

**Release Right Store** runs on pushes to main. A GitHub Actions schedule checks every 20 minutes for merges that did not emit a push event or arrived during another build. Each run takes the oldest unreleased first-parent commit touching application, build or packaging paths. Documentation and CI-only changes are skipped. The first release is 1.9.12 (Android code 31), following the unpublished 1.9.11 draft.

The previous release tag supplies the version and Android code. Each patch increments both. When the main catalog needs an update, the release tag points to a version-only commit based on the selected main commit. Build from the tag to reproduce the release. All jobs use that exact SHA. Publication requires a signed APK, installers, checksums and matching GitHub asset digests.

For a failed build, inspect the failed job and re-run it in Actions. To retry all jobs, run **Release Right Store** manually on main. Scheduled runs skip an already prepared tag. An existing tag must match the intended source and version. Upload retries can replace assets in an unpublished draft only. Never move a published tag.

Windows installers and the portable archive use the fork's unsigned build. macOS disk images and packages are built for Apple Silicon and Intel. Linux builds include Debian packages, AppImage and Arch packages.

## Android signing

For CI signing, add the repository Actions secrets `RIGHT_STORE_ANDROID_KEYSTORE` (base64-encoded PKCS#12 keystore with alias `right-store`) and `RIGHT_STORE_ANDROID_KEYSTORE_PASSWORD`. Reuse the same signing key for each Right Store release so Android accepts updates. Keep a private backup of the keystore and its password.

You can also build `:androidApp:assembleRelease`, sign and verify the resulting unsigned APK with Android SDK Build Tools, and attach it as `Right-Store-<version>.apk` to the release on the same commit.

Homebrew, Scoop, and WinGet workflows in this repository target the upstream distribution channels. The fork distributes its packages through GitHub Releases.
