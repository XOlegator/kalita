<!--
SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
SPDX-License-Identifier: GPL-3.0-only
-->

# Android Releases and F-Droid Publishing

> **Status (2026-12-19):** F-Droid submission (`fdroid/fdroiddata!63108`) is currently paused
> because F-Droid rejected the initial request due to the project's age. Signed Android APKs
> continue to be built and published in GitHub Releases (`Kalita-vX.Y.Z-android.apk`); F-Droid
> metadata/polling upload (`android-version.txt`) and `fdroid lint`/`scanner` CI checks are
> disabled until we re-submit.

Kalita ships its Android application (`io.github.xolegator.kalita`) through GitHub Releases
using reproducible builds, keeping the recipe and Fastlane metadata ready for a future **F-Droid**
re-submission. Because the release APK built by GitHub Actions and the unsigned APK built from
source remain byte-for-byte identical, re-enabling F-Droid later will preserve seamless upgrades
between GitHub Releases and F-Droid.

## How the Automated Release Flow Works

1. Regular PRs merge into `main` using Conventional Commits.
2. `release-please` opens/updates the release PR and updates `.release-please-manifest.json` and
   `CHANGELOG.md`.
3. Merging the release PR creates tag `vX.Y.Z` and a GitHub Release, which triggers
   [`.github/workflows/release.yml`](../.github/workflows/release.yml).
4. The `build-android` job:
   - builds `:modules:app-android:assembleRelease` with `-Pfdroid` (keeping `app-desktop`/Qt out
     of the build graph);
   - signs the APK using the keystore provided via GitHub Actions secrets;
   - verifies the APK signature with `apksigner verify`;
   - writes `android-version.txt` (`versionCode=...` and `versionName=...`) via Gradle's
     `:modules:app-android:writeAndroidVersionInfo`;
   - uploads `Kalita-vX.Y.Z-android.apk` and `android-version.txt` alongside desktop artifacts,
     merged `SHA256SUMS`, and SLSA build provenance attestations.
5. F-Droid's `checkupdates` bot polls
   `https://github.com/XOlegator/kalita/releases/latest/download/android-version.txt`, detects the
   new `versionCode`/`versionName`, checks out tag `vX.Y.Z`, builds from source with `-Pfdroid=true`,
   verifies byte-for-byte equivalence against `Kalita-vX.Y.Z-android.apk`, and publishes the
   signed APK automatically.

## Reproducibility Safeguards

Configured in `build-logic/src/main/kotlin/kalita.android-app.gradle.kts` and
`build-logic/src/main/kotlin/kalita/buildlogic/PatchJackcessForAndroidTask.kt`:

- `dependenciesInfo { includeInApk = false; includeInBundle = false }` — removes AGP's encrypted
  Google Play dependency signing block (rejected by F-Droid and non-reproducible).
- `buildTypes.release.vcsInfo { include = false }` — omits `META-INF/version-control-info.textproto`.
- `PatchJackcessForAndroidTask` sorts JAR entries by name and writes a fixed DOS-epoch timestamp
  (`1980-01-01T00:00:00`).
- Release signing is enabled only when all four `KALITA_ANDROID_KEYSTORE_*` / `KALITA_ANDROID_KEY_*`
  environment variables are set, so F-Droid's buildserver and local unsigned builds work out of the
  box without secrets.
- CI (`fdroid-check` in `.github/workflows/ci.yml`) builds the unsigned release APK twice from two
  different working directories and verifies byte-for-byte SHA-256 equality, and runs `fdroid lint`
  and `fdroid scanner` in the official `fdroidserver` container.

## One-Time Maintainer Setup

### 1. Generate the Android Release Signing Key (Offline)

Create a dedicated PKCS#12 keystore on a trusted machine and back it up offline in at least two
secure locations (losing this key makes in-place app updates impossible):

```bash
keytool -genkeypair -v \
  -keystore kalita-release.p12 \
  -storetype PKCS12 \
  -alias kalita-release \
  -keyalg RSA \
  -keysize 4096 \
  -validity 10000 \
  -dname "CN=Oleg Ekhlakov, O=Kalita, C=RS"
```

Extract the public SHA-256 certificate fingerprint (needed for F-Droid's `AllowedAPKSigningKeys`):

```bash
keytool -list -v -keystore kalita-release.p12 -alias kalita-release \
  | awk '/SHA256:/ {gsub(/:/, "", $2); print tolower($2)}'
```

Encode the keystore to single-line base64 for GitHub Actions (redirect to a temporary file rather
than printing to the terminal, since `base64 -w 0` omits a trailing newline):

```bash
umask 077 && base64 -w 0 kalita-release.p12 > kalita-release.b64
# Copy the contents of kalita-release.b64 into the ANDROID_KEYSTORE_BASE64 secret, then delete it:
rm -f kalita-release.b64
```

### 2. Configure GitHub Repository Secrets

Add the following four secrets under `Settings → Secrets and variables → Actions → Repository secrets`:

| Secret name | Value |
|---|---|
| `ANDROID_KEYSTORE_BASE64` | Single-line base64 encoding of `kalita-release.p12` |
| `ANDROID_KEYSTORE_PASSWORD` | Keystore password |
| `ANDROID_KEY_ALIAS` | Key alias (e.g. `kalita-release`) |
| `ANDROID_KEY_PASSWORD` | Key password (for PKCS12, identical to keystore password) |

After adding the secrets, verify with a manual `workflow_dispatch` run of `release.yml`
(`upload: false` first, then `upload: true` on the target release tag).

### 3. Register and Submit the App to F-Droid (`fdroiddata`)

1. Create or log into a **GitLab.com** account.
2. Fork [`https://gitlab.com/fdroid/fdroiddata`](https://gitlab.com/fdroid/fdroiddata).
3. Copy [`packaging/fdroid/io.github.xolegator.kalita.yml`](../packaging/fdroid/io.github.xolegator.kalita.yml)
   into `metadata/io.github.xolegator.kalita.yml` in your fork:
   - uncomment `Binaries:` and `AllowedAPKSigningKeys:` and paste the 64-character lowercase SHA-256
     fingerprint from step 1;
   - ensure `Builds`, `CurrentVersion`, and `CurrentVersionCode` match the latest GitHub Release tag
     that already contains `Kalita-vX.Y.Z-android.apk` and `android-version.txt`.
4. Open a Merge Request against `fdroid/fdroiddata` (`master`) using the "New App" template.
5. Watch the GitLab CI pipeline on the MR (`fdroid lint`, `fdroid build`, reproducibility check)
   and respond to reviewer feedback. Once merged, future releases are picked up automatically.

## Store Metadata and Screenshots

Store descriptions, icon, feature graphic, and screenshots live in
[`fastlane/metadata/android/`](../fastlane/metadata/android/) (`en-US`, `ru-RU`, `sr`).
F-Droid picks up updates from this directory on each newly tagged release.
When adding phone screenshots under `fastlane/metadata/android/en-US/images/phoneScreenshots/`
(and localized folders), use synthetic/demo data only — never personal financial records.
