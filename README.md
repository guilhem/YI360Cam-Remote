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

[![Latest APK downloads](https://img.shields.io/github/downloads/nickdeezy1/YI360Cam-Remote/latest/Yi360Remote.apk?label=Latest%20version%20downloads&color=blue)](https://github.com/nickdeezy1/YI360Cam-Remote/releases/latest)

1. Download the APK from the GitHub release linked above.
2. Allow installation from this source if Android requests permission.
3. Install **YI 360 Remote** on your Android phone.
4. **Turn on the YI 360 VR camera.** Use the physical buttons on the camera to navigate its screen/menu and **enable Wi-Fi**. Use the up/down buttons to navigate and the power/shutter/OK button to confirm.
5. On your phone, open **Android Settings → Wi-Fi** and connect to the network broadcast by your YI 360 camera. The Wi-Fi network name can differ between cameras.
6. If Android warns **“Connected without internet”** or asks whether to stay connected, **stay connected to the camera's Wi-Fi**. This is normal: the camera's Wi-Fi provides a direct local connection, not internet service.
7. Open **YI 360 Remote** and confirm it displays **Camera Connected**.

### Google Play Protect notice

YI 360 Remote is an independent app downloaded from GitHub, not the Google Play Store. You may see a Play Protect warning during installation.

<p align="center"><img src="docs/screenshots/play-protect-warning.jpg" alt="Google Play Protect installation warning" width="310"></p>

To continue, tap **More details → Install anyway** (or **Install anyway** if already shown), then follow Android's prompts. Only install the APK from this project's GitHub Releases. The specific reason for the warning hasn't been confirmed.

## Notes

- Developed for the **YI 360 VR (V10)**; behavior may vary by firmware.
- The camera's Wi-Fi has no internet access. Switch to mobile data or regular Wi-Fi to check for app updates.
- Battery and SD indicators show `--` when the camera doesn't provide reliable values.
- This is an **unofficial independent project**, not affiliated with or endorsed by YI Technology.

---

*Created for YI 360 owners who want a simple way to control their camera from Android.*
