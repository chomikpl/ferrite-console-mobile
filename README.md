# Ferrite Console Mobile

## Publish an Android release

The GitHub Actions workflow runs tests and compiles the project on pushes to `main`. A tag in `vMAJOR.MINOR.PATCH` form builds a signed production APK, sets `versionName` from the tag and calculates an increasing `versionCode`, then publishes the APK as a GitHub Release asset. Release notes are generated from commits and pull requests.

Before the first release, configure these repository Actions secrets:

- `ANDROID_KEYSTORE_BASE64`: base64 encoded release keystore.
- `ANDROID_KEYSTORE_PASSWORD`: keystore password.
- `ANDROID_KEY_ALIAS`: signing key alias.
- `ANDROID_KEY_PASSWORD`: signing key password.

There was no release signing configuration or keystore in this repository. If you have the signing key used by the currently installed app, use that key. Otherwise create a release key once (keytool prompts for passwords and identity details):

```sh
keytool -genkeypair -v -keystore ferrite-release.jks -alias ferrite-release -keyalg RSA -keysize 2048 -validity 10000
```

Securely back up this keystore and use the same file and credentials for every release. If an existing installed copy must accept these updates, its signing identity must match this keystore; a different key cannot update it. This repository did not contain a release keystore, so the signing identity of previously installed builds cannot be confirmed here. Never commit the keystore or passwords. The workflow fails instead of publishing an unsigned APK when secrets are missing.

To encode the keystore for `ANDROID_KEYSTORE_BASE64`, run `base64 -w 0 release-signing.jks` on Linux/macOS, or `[Convert]::ToBase64String([IO.File]::ReadAllBytes('release-signing.jks'))` in PowerShell, then paste the output directly into the secret.

Publish a version:

1. Update the application as needed, commit, and push to `main`.
2. Create and push a version tag (replace `1.0.1` with the next version):

   ```sh
   git tag v1.0.1
   git push origin v1.0.1
   ```

3. Wait for the **Android CI and Release** workflow to finish.
4. Download `Ferrite-Console-Mobile-v1.0.1.apk` from the repository's Releases page.

The release workflow runs `./gradlew --no-daemon test` and `./gradlew --no-daemon :app:assembleRelease`. Main branch builds use `./gradlew --no-daemon :app:assembleDebug`. The release task expects the four signing values listed above.
