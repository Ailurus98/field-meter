# Field Meter · Android sensor toolbox

Field Meter is a free, open-source **Android sensor toolbox**. Use the sound meter and compass to check noise levels and find north, or open the GPS speedometer, bubble level, lux meter and magnetometer. The app works offline with no ads, account or internet permission.

**[Download the signed APK](https://github.com/Ailurus98/field-meter/releases/latest/download/Field-Meter.apk)** · [Release notes](https://github.com/Ailurus98/field-meter/releases/latest)

Android 6.0 and later · MIT license · Java

## Trailer

https://github.com/user-attachments/assets/18316a0d-c1c2-434e-a6ff-e38b73fe4884

## Inside the app

| Compass | Light meter | G-force |
| --- | --- | --- |
| ![Compass showing magnetic heading, field strength and accuracy](docs/media/compass.png) | ![Lux readings with a live graph and maximum](docs/media/light.png) | ![G-force graph and resettable peak](docs/media/gforce.png) |

Screenshots and trailer use simulated sensor readings. Available tools depend on your phone’s hardware.

If Field Meter helps you, star the repository to bookmark it or [report a device issue](https://github.com/Ailurus98/field-meter/issues/new) with your phone model and Android version.

## Instruments

### Sound meter and spectrum analyzer

The **decibel meter for Android** estimates sound pressure level (dB SPL) using your phone’s microphone. See the average, minimum, peak and dominant frequency. Choose flat or approximate A-weighting and continuous, 10, 30 or 60 second measurement. For better estimates, calibrate against a reference sound meter using the same weighting. Microphone processing, clipping and frequency response limit accuracy.

### Compass, GPS and other sensors

- **Speed** starts automatically when opened with precise location permission. A fresh location estimate may appear before satellite lock. Trip statistics and acceleration use satellite speed, skipping poor accuracy readings and gaps. Switch between km/h, mph and knots. Trip totals are held in memory.
- **GPS** continues across instruments. To track while the app is off screen, enable Continue GPS in background and allow notifications. Stop background tracking in the notification or pause GPS in the app. Keeping GPS active uses additional battery.
- **Satellites and Altitude** show available GNSS data, fix accuracy and WGS84 ellipsoid height. No pressure sensor is used.
- **Level and Angle** support surface and edge measurements and a relative reference. **Compass** shows your bearing at the fixed top marker, with a rotating dial, field strength and sensor accuracy. Choose magnetic or location-corrected true north. Keep away from magnets.
- **Vibration and G-force** use linear acceleration or a gravity-filtered fallback. The g reading excludes gravity. Frequency estimates depend on sample timing and sensor bandwidth.
- **Light, Magnetic and Sensors** show illuminance, field strength and available hardware. Light switches between Front and Back when Android exposes separate named sensors. Default means the sensor position is unspecified. Back readings have their own graph and maximum.

## Display and privacy

Open **Settings → Arrange tiles** to change the dashboard order. Hold and drag a tile, or tap it and then its destination. Tap **Save** and **Done** to see the result. **Reset to default** restores the original order when saved.

Tap the sliders icon to open Settings and choose Dark (default) or Light, adjust digit contrast, keep the screen awake, toggle touch feedback or choose speed units. Tap the four corners to expand an instrument. Tap them again or press Back to restore the details. The clock icon opens History. Landscape follows the Android auto-rotate setting. Add the shortcut widget from the launcher. This is an independent project.

Dark mode keeps a pure black background behind the glass controls. In light mode, panels refract the app’s backdrop on Android 13 and newer with hardware acceleration. Older devices use translucent panels.

Open **Sound → Advanced** for Spectrum and Vibration. Open **Speed → Advanced** for G-force and Satellites. Light, Magnetic and G-force show a live graph and all-time maximum below the reading. **Level** groups Level, Angle and GPS Altitude. Controls, instrument indicators, graphs, the widget and launcher icon use the Android 12+ system accent, with a blue fallback on older devices. Dialogs use background blur where supported.

**History → Records** automatically keeps each metric’s highest value and time, plus a graph of the last 120 active seconds. Each point represents the highest value in a sampled second. Gaps are compressed. Signed readings use the largest numeric value. GPS speed and trip records use accepted satellite fixes. Records are stored locally across sessions, including across calibration changes. Clear records to start fresh. This leaves manual saves intact.

Save reading stores a timestamp and displayed measurement on the device. Use History → Saved to export a CSV to a destination you choose. The app does not save audio or GPS routes.

## Install

Download the signed **Field-Meter.apk** from [Releases](../../releases/latest) and open it on an Android device running Android 6.0 or later. Allow microphone access when starting the sound meter.

## Build from source on Windows

Install JDK 21, Android SDK Platform 35, and Android SDK Build Tools 36.0.0. Set `JAVA_HOME` to the JDK directory, then run:

```powershell
pwsh -File ./build.ps1 -SdkRoot "C:/path/to/Android/Sdk"
```

The script produces `build/Field-Meter-unsigned.apk`. Sign it with your own Android signing key to install a local build.

## Run the numerical checks with a JDK

```sh
javac -d build/tests app/src/GpsAcceleration.java app/src/Trip.java app/src/Series.java app/src/Spectrum.java tests/Measurements.java
java -cp build/tests app.fieldmeter.tools.Measurements
```
