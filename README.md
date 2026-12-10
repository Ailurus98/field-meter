# Field Meter

Field Meter combines sound, level, motion, and compass tools for Android. Its monochrome interface uses seven-segment watch digits.

- **Sound** shows estimated dB SPL, average, peak, and a short history. Use **Calibrate** with a reference sound meter to calibrate for your phone.
- **Level** checks flat surfaces and edges. Use **Set zero** to measure relative to a reference surface.
- **Motion → GPS** shows speed in km/h and estimates acceleration and braking in m/s². Tap **Start GPS** the first time to grant precise location. After that, tracking starts when you open the GPS view and continues while you switch tools inside Field Meter. Tap **Pause GPS** to stop until you start again or reopen the GPS view.
- **Motion → Vibration** shows live and peak acceleration magnitude in m/s² without GPS. It uses the linear acceleration sensor when available, with a gravity-filtered accelerometer fallback.
- **Compass** shows magnetic heading in degrees with a dotted dial and a red north marker. It requires a magnetometer.

## Install

Download the signed **Field-Meter.apk** from [Releases](../../releases/latest) and open it on an Android device running Android 6.0 or later. Allow microphone access when starting the sound meter.

## Build from source on Windows

Install JDK 21, Android SDK Platform 35, and Android SDK Build Tools 36.0.0. Set `JAVA_HOME` to the JDK directory, then run:

```powershell
pwsh -File ./build.ps1 -SdkRoot "C:/path/to/Android/Sdk"
```

The script produces `build/Field-Meter-unsigned.apk`. Sign it with your own Android signing key to install a local build.
