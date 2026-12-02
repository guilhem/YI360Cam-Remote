## Download YI 360 Remote for Android

**[Download the compiled Android APK](https://github.com/nickdeezy1/YI360Cam-Remote/actions/runs/46955537167/artifacts/15644224242)**

The APK was successfully compiled using GitHub Actions on December 2, 2026.

### Installation

1. Open the download link above.
2. Under **Artifacts**, click **Yi360Remote-debug-apk**.
3. Extract the downloaded ZIP.
4. Transfer `app-debug.apk` to your Android phone.
5. Open the APK to install the application.

### Features

- Remote 360° photo capture
- Start and stop video recording (experimental)
- Live camera preview (experimental)
- Photo countdown timer
- Access to camera photos
- Direct Wi-Fi connection — no YI account required

**Note:** This is an experimental, debug-signed APK. Compilation succeeded, but the app has not yet been tested on an Android phone. GitHub build artifacts eventually expire; a fresh APK can be generated from the Actions tab.

# YI 360 Remote (experimental)

Native Android app without the discontinued YI app. Uses camera Wi-Fi at 192.168.42.1, JSON TCP API port 7878, photo command 769, and tentative video commands 513/514. The photo API has been tested manually; video commands and Android RTSP preview have NOT been verified on the camera.

## Build without Android Studio

Upload these files to a GitHub repository and open Actions > Build installable APK > Run workflow. Download the `Yi360Remote-debug-apk` artifact, unzip it, and install `app-debug.apk` on your Android phone. A GitHub account is required for this *build route*, not for using the app. No Google Play developer registration is needed. GitHub Actions signs debug APKs automatically via Android Gradle Plugin.

## Usage

Connect Android Wi-Fi to the camera SSID, accept 'stay connected without internet', launch the app. Press Take Photo, or test Start/Stop Video. Preview uses Android's built-in VideoView RTSP support, which varies by device and may not work; a future version could use Media3 RTSP. Camera gallery opens /DCIM/ and Android Back returns to the previous screen/activity (currently not to controls; reopen app).

## Limitations

No APK was compiled or device-tested in this environment because Android SDK downloads were unavailable. This is a buildable prototype, not a verified release. Video controls require on-camera verification. No automatic Wi-Fi association. Avoid distributing a debug build broadly.
