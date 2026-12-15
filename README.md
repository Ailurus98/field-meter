# Field Meter 2.2

A free, MIT-licensed Android instrument dashboard. The Java app processes samples locally with the Android platform APIs. No account, network permission, proprietary analytics, hosted service, MATLAB runtime or third-party libraries are required.

## Instruments

- **Sound and Spectrum** show estimated SPL, energy average, minimum, peak and dominant tone. Choose flat or approximate A-weighting and continuous, 10, 30 or 60 second measurement. Calibrate with a steady sound and a reference meter using the same weighting. Microphone processing, clipping and frequency response limit accuracy.
- **Speed** starts automatically when opened with precise location permission. A fresh location estimate may appear before satellite lock. Trip statistics and acceleration use satellite speed, skipping poor accuracy readings and gaps. Switch between km/h, mph and knots. Trip totals are held in memory.
- **GPS** continues across instruments. To track while the app is off screen, enable Continue GPS in background and allow notifications. Stop background tracking in the notification or pause GPS in the app. Keeping GPS active uses additional battery.
- **Satellites and Altitude** show available GNSS data, fix accuracy and WGS84 ellipsoid height. No pressure sensor is used.
- **Level and Angle** support surface and edge measurements and a relative reference. **Compass** supports magnetic north and location-corrected true north. Keep away from magnets.
- **Vibration and G-force** use linear acceleration or a gravity-filtered fallback. The g reading excludes gravity. Frequency estimates depend on sample timing and sensor bandwidth.
- **Light, Magnetic and Sensors** show illuminance, field strength and available hardware. Hardware support varies.

## Display and privacy

Open Settings to choose Dark (default) or Light, adjust digit contrast, keep the screen awake, toggle touch feedback or choose speed units. Tap Full to pin the instrument and hide scrolling controls. Tap Exit or press Back to restore the details. Landscape follows the Android auto-rotate setting. Add the shortcut widget from the launcher. This is an independent project.

Open **Sound → Advanced** for Spectrum or Vibration. Switch to G-force inside Vibration. **Level** groups Level, Angle and GPS Altitude. Controls, instrument indicators, graphs, the widget and launcher icon use the Android 12+ system accent, with a blue fallback on older devices. Dialogs use background blur where supported.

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
