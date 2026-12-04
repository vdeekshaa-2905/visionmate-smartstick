# VisionMate SmartStick — implementation specification

## Scope and status
This repository is a browser demo plus an Android Studio starter and Arduino Uno firmware prototype. The Android project can be built into an APK; it is not a certified mobility aid. The prototype deliberately asks the user to review and send emergency SMS messages. The included ML Kit model provides generic image labels only and is **not** trained or validated to recognize potholes, standing water, metal rods, cars or bicycles. Do not rely on it for hazard avoidance. A task-specific model, representative training data, field validation and safety testing are required before making those claims.

## Proposed system architecture
- **Arduino Uno sensor hub:** HC-SR04 front distance, analog water-contact sensor, MPU-6050 IMU, NEO-6M GPS, HC-05 Bluetooth Classic serial. Arduino reports measurements/events; it does not run camera AI.
- **Android phone:** GPS (preferred for SOS), camera, on-device image labeling, text-to-speech, accelerometer fall heuristic, paired HC-05 serial reader, family contact configuration and SOS composer.
- **Emergency delivery:** initial implementation uses Android's SMS composer (`ACTION_SENDTO`), allowing the user to review recipients, location and message before sending. This needs no Twilio credential/backend and does not silently send messages. For automatic SMS API delivery, deploy a consented backend (for example Twilio) with secrets stored server-side, authenticated devices, rate limiting, delivery receipts and an opt-in/contact verification flow. Never embed API credentials in the APK or static GitHub Pages.
- **Companion app:** native Android source is under `android/`; build a debug APK in Android Studio/Gradle. No signing key or compiled APK is committed.

## Hardware bill of materials / wiring (prototype)
Use a regulated 5 V supply for the Uno; power sensors/modules according to their exact board datasheets. **Uno GPIO is 5 V and HC-05 RX is commonly 3.3 V logic: use a resistor divider/level shifter on Uno TX → HC-05 RX.** Do not connect a Li-ion cell directly to 5 V. Use a protected, correctly rated power module and enclosure.

| Part | Uno connection | Purpose / notes |
|---|---|---|
| HC-SR04 | TRIG D7, ECHO D8 | Front range; mount aligned to cane, tune minimum/maximum range |
| Water/contact sensor module | Analog A0 | Calibrate threshold for the chosen sensor; keep electronics insulated |
| MPU-6050 | SDA A4, SCL A5, VCC/GND per breakout | IMU for experimental fall/impact event; library: Adafruit_MPU6050 + Adafruit Unified Sensor |
| NEO-6M GPS | TX → D4 (SoftwareSerial RX), RX → D3 (SoftwareSerial TX, optional) | Outdoor location; GPS needs sky view; TinyGPSPlus parses NMEA |
| HC-05 | TX → D0 (Uno RX), RX ← D1 (Uno TX via level shifter) | Bluetooth Classic SPP telemetry. Disconnect HC-05 from D0/D1 while uploading firmware; USB serial and Bluetooth share hardware UART. |
| Battery/regulator | regulated 5 V → Uno 5V only if regulator is stable; otherwise VIN/barrel per board spec | Verify current budget, polarity and thermal limits |

**Important Uno limitation:** GPS uses SoftwareSerial while HC-05 uses the hardware UART. The UART is also shared with USB upload/debug. Avoid verbose USB logging in normal operation; disconnect the HC-05 during programming. GPS update rates and serial reliability must be tested on the assembled device.

## Firmware telemetry contract
Firmware emits one JSON object per line over HC-05 SPP. The Android reader accepts conservative event markers and does not use distance alone to guess object identity.

```json
{"distance_cm":72,"water":false,"fall":false,"lat":12.971600,"lon":77.594600,"event":"OBSTACLE"}
```

Fields: `distance_cm` integer or `-1` when unavailable; `water` boolean; `fall` boolean; GPS coordinates numeric or `null`; event is `OBSTACLE`, `FALL`, or `STATUS`. Firmware should sample at a bounded rate (about 2 Hz), reject invalid ultrasonic echoes, and debounce water/fall events. No telemetry is encrypted by HC-05; pair only in a controlled prototype and do not send sensitive data over untrusted Bluetooth.

## Hazard recognition requirements
Generic pretrained labels are insufficient for the requested taxonomy. Train/evaluate a compact TensorFlow Lite object detector on images captured from cane height and under day/night, indoor/outdoor and wet/dry conditions. Required classes: `person`, `car`, `bicycle`, `metal_rod`, `pothole`, `standing_water`, and `unknown_obstacle`. For each frame, return class, confidence and bounding box; announce only high-confidence results, throttle/repeat safely, and say “uncertain object” below the threshold. Include hard negatives and separate test data, measure per-class precision/recall, glare/night failure rates and latency, and have a mobility-accessibility expert review. Until that model is trained and validated, the app must label its output as generic and informational.

Water sensor and camera water/pothole results are independent signals. Sensor contact detects only where the cane tip touches; a forward camera model can estimate visible hazards but cannot guarantee detection. Do not present either as a substitute for established cane technique.

## Fall/SOS behavior and privacy
- Prototype fall heuristic uses phone accelerometer free-fall/impact thresholds and is prone to false positives/misses. Firmware can additionally report an MPU-6050 event. Neither is medically validated.
- Current behavior creates a user-reviewed SMS draft. Add a visible cancel/countdown and manual SOS in a production UX; never auto-send without explicit, legally reviewed consent and reliable safeguards.
- Contact numbers are entered locally in the app and must include country code. The current starter does not upload contacts, location or camera frames to a server. Android location/camera permissions are requested at runtime.
- Background tracking and reliable fall detection require a foreground service, notification, battery-exemption guidance and lifecycle/reboot testing; this starter intentionally runs while the screen/activity is active.

## Build and verification
Install Android Studio with JDK 17 and Android SDK 35. Open `android/` as a project and build the `app` debug variant. CLI equivalent when Gradle is installed:

```sh
cd android
gradle assembleDebug
```

Output: `android/app/build/outputs/apk/debug/app-debug.apk`. Hardware libraries for the `.ino` sketch: TinyGPSPlus, Adafruit MPU6050 and Adafruit Unified Sensor. The Arduino sketch is a prototype and requires threshold calibration and bench testing before use.

## Before real-world use
1. Train, quantize and integrate the custom hazard detection model; verify licenses and test set performance.
2. Test the exact Uno, HC-05, sensors, power supply and enclosure; verify UART/GPS behavior and sensor calibration.
3. Conduct accessibility, false-alarm, missed-alarm, range, water ingress and battery tests with qualified users/experts.
4. Decide whether SOS remains user-confirmed SMS or uses a secured backend provider; configure consent, recipient verification and operational monitoring.
5. Add foreground service/background location only after privacy disclosures, battery behavior and platform-policy review.
6. Sign/release APK with a protected signing key; never commit signing keys or API secrets.
