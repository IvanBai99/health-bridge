# Automated Android builds and releases

The workflow [Android build and signed release](.github/workflows/android-release.yml) builds and tests on pushes to main, version tags, or a manual trigger. A tested unsigned APK and test reports are stored as workflow artifacts. A release is published **only** from a matching version tag (e.g. `v0.9.4`), in the maintained repository, and only when both signing secrets are present. The release job verifies the checksum, signs, checks the APK signature and alignment, and publishes a beta Release with the signed APK and its SHA-256. It refuses to replace an existing Release.

The signing job is separate from the build job, does not check out source or run project build scripts, and only uses credentials from GitHub Secrets for that step. Do not run signing on pull requests.

## One-time owner signing setup

Create and retain your own PKCS12 Android signing keystore securely. If you already have an existing installed version, the same certificate must sign future updates or the user must reinstall. Never commit the keystore or its password.

On a computer with JDK and GitHub CLI installed, authenticate yourself to GitHub CLI and create the key interactively:

```bash
keytool -genkeypair -storetype PKCS12 -keystore healthbridge-release.p12 -alias healthbridge -keyalg RSA -keysize 3072 -validity 10000 -dname "CN=Health Bridge Release"
base64 < healthbridge-release.p12 | tr -d '\r\n' | gh secret set HEALTH_BRIDGE_KEYSTORE_B64 --repo IvanBai99/health-bridge
gh secret set HEALTH_BRIDGE_KEYSTORE_PASSWORD --repo IvanBai99/health-bridge
```

Enter the same keystore password in the last command at the secure prompt. Store the original keystore and password in a secure local backup. The repository's Actions Secrets are encrypted but privileged workflows and administrators can use them; limit write access and protect version tags. The two secret names should appear in repository Settings → Secrets and variables → Actions, without revealing their values.

If Actions is disabled on a fork, enable the workflow in the Actions tab before running it. Missing signing secrets should result in an unsigned artifact only, not a fake signed release.

## Trigger

After the intended source is committed to main, its Gradle versionName matches the tag, and the owner is ready to release:

```bash
git tag v0.9.4
git push origin v0.9.4
```

Review the run in the Actions tab; only a passing build can reach the signed beta release job.
