# YI 360 Remote

**An independent Android remote for the YI 360 VR (V10) camera.**

YI 360 Remote connects to your camera over Wi-Fi so you can take pictures, record videos, explore a live 360° panorama, and manage media without relying on the original camera app.

<p align="center"><img src="docs/screenshots/main-screen.jpg" alt="YI 360 Remote home screen" width="310"></p>

## What it does

- **Live 360° preview:** Swipe to look around, use fullscreen viewing, or reset the view.
- **Photo and video controls:** Take photos, start/stop recording, and set a photo timer.
- **Gallery:** Browse camera photos and videos with the newest first.
- **Downloads:** Save selected photos and videos to your phone in `DCIM/Yi360`.
- **SD card management:** Select camera files for deletion, with a confirmation prompt. *Deletion depends on firmware support; test with a disposable file first.*
- **Battery and storage:** Show percentages when the camera supplies valid readings.
- **Wi-Fi keepalive and updates:** Help maintain the camera connection and check for new releases through GitHub.

## Download and install

**[Download the latest Android APK](https://github.com/nickdeezy1/YI360Cam-Remote/releases/latest/download/Yi360Remote.apk)**

1. Download the APK from the GitHub release linked above.
2. Allow installation from this source if Android requests permission.
3. Install and open **YI 360 Remote**.
4. Enable your YI 360 camera's Wi-Fi and connect your phone to its network.

### Google Play Protect warning

YI 360 Remote is distributed as a standalone APK through GitHub, **not through the Google Play Store**. When installing it, you may see a Google Play Protect warning like the one below.

<p align="center"><img src="docs/screenshots/play-protect-warning.jpg" alt="Example Google Play Protect harmful app blocked warning" width="310"></p>

**Why this appears:** Play Protect scans apps installed outside Google Play and can flag them based on its security checks. The exact reason **this app** was flagged has not been established. Distribution outside the Play Store alone does not prove the warning is a false positive, and the warning should be taken seriously.

If you have verified that the APK is from **this project's official GitHub Releases** and you understand and accept the risk of overriding the warning, some Android versions offer **More details → Install anyway**. On other versions, including the screenshot above, **Install anyway** is displayed directly. Android's wording and available options may differ. Do not bypass the warning for an APK you do not trust.

## Notes

- Developed for the **YI 360 VR (V10)**; behavior may vary by firmware.
- The camera's Wi-Fi has no internet access. Switch to mobile data or regular Wi-Fi to check for app updates.
- Battery and SD indicators show `--` when the camera doesn't provide reliable values.
- This is an **unofficial independent project**, not affiliated with or endorsed by YI Technology.

---

*Created for YI 360 owners who want a simple way to control their camera from Android.*
