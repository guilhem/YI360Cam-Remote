# YI 360 Remote — v0.3 (experimental)

Android remote for the YI 360 VR camera at `192.168.42.1`.

## Download the APK

[Download latest signed Android APK](https://github.com/nickdeezy1/YI360Cam-Remote/releases/latest/download/Yi360Remote.apk)

**Features:** capture photos, video start/stop (camera-dependent), Media3 RTSP preview (device-dependent), in-app camera gallery, Wi-Fi settings shortcut with default password `1234567890`, and **Check for app updates**.

## In-app update workflow

1. Disconnect from camera Wi-Fi and reconnect to normal internet Wi-Fi or cellular data.
2. Open the app and tap **Check for app updates**.
3. If an update exists, tap **Download update**.
4. On first use Android may ask to allow *Install unknown apps* from YI 360 Remote. Enable it and return to the app. Tap **Check for app updates** again.
5. Approve installation in Android's system installer.

Updates are downloaded **inside the app**, with no browser/ZIP step. Installation still requires Android's confirmation. The app checks GitHub's latest release and optionally verifies the asset's SHA-256 digest when supplied by GitHub.

## One-time signing setup (required for updates)

Android only permits an app to update an installed copy if the package name AND signing certificate match. Previously published experimental debug builds were signed by a temporary GitHub runner key; those will not update in place.

**Do this once before publishing v0.3:**

1. Keep the provided `Yi360Remote-signing-key.p12` and `Yi360Remote-signing-secrets-PRIVATE.txt` **private**. Do not commit them to this repository.
2. Open [Actions repository secrets](https://github.com/nickdeezy1/YI360Cam-Remote/settings/secrets/actions).
3. Create two repository secrets named `APK_KEYSTORE_BASE64` and `APK_KEY_PASSWORD`, using the corresponding values in the private text file.
4. Upload the contents of `Yi360Remote-v0.3-Project.zip` to this repository (preserving folders) and run the build workflow.
5. **Uninstall your previously installed debug APK once**, then install the new signed v0.3 APK. All subsequent versions built with the same two secrets will update in place.

**Back up the private signing files.** Without the same signing key, future builds cannot update installed apps. Do not share the signing files with users or store them in a public repo.

## Build without Android Studio

GitHub Actions installs Java 17, Android SDK 35, Gradle 8.9 and produces a signed release APK, then publishes it under GitHub Releases. The workflow requires the two signing secrets above; it intentionally fails rather than publishing an APK signed with an inconsistent key.

## Limitations

Media3 RTSP preview and gallery are implemented but not yet verified with the user's specific camera firmware; videos and 360-image behavior may vary. Video commands `513` / `514` are experimental, whereas photo command `769` worked in a direct API test. Internet is required to check/download updates, and the YI camera's Wi-Fi has no internet. This is an experimental app, not a verified Play Store release.
