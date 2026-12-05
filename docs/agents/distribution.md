# Right Store releases

Run **Build Desktop Platform Installers** from the Actions tab on the commit to release, or push that commit to `generate-installers`. The workflow reads `projectVersionName` from `gradle/libs.versions.toml`, builds the platform packages, and creates a draft GitHub release named `v<version>`. It can add missing assets to a release for the same commit.

Windows installers and the portable archive use the fork's unsigned build. macOS disk images and packages are built for Apple Silicon and Intel. Linux builds include Debian packages, AppImage and Arch packages.

## Android signing

For CI signing, add the repository Actions secrets `RIGHT_STORE_ANDROID_KEYSTORE` (base64-encoded PKCS#12 keystore with alias `right-store`) and `RIGHT_STORE_ANDROID_KEYSTORE_PASSWORD`. Reuse the same signing key for each Right Store release so Android accepts updates. Keep a private backup of the keystore and its password.

You can also build `:androidApp:assembleRelease`, sign and verify the resulting unsigned APK with Android SDK Build Tools, and attach it as `Right-Store-<version>.apk` to the release on the same commit.

Homebrew, Scoop, and WinGet workflows in this repository target the upstream distribution channels. The fork distributes its packages through GitHub Releases.
