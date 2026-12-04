# VisionMate SmartStick

VisionMate is currently a standalone browser prototype. The `android/` directory adds a native Android Studio starter that can build a debug APK, and `firmware/arduino/` contains an experimental Uno sensor-hub sketch. The design and wiring limits are in [docs/VISIONMATE_SPEC.md](docs/VISIONMATE_SPEC.md).

**Safety note:** This is not a certified mobility aid. The Android camera currently provides generic image labels, not reliable detection of potholes, water, rods, cars or bicycles. A task-specific, tested model is still required. Fall detection is heuristic. SOS opens a prefilled SMS for the user to review and send; the app does not silently alert family.

## Android starter
Open `android/` in Android Studio (JDK 17, Android SDK 35), then build the `app` debug variant. If Gradle is installed, run `cd android && gradle assembleDebug`. Add family numbers with country codes in the app; pair an HC-05 and enter its Bluetooth MAC address to receive the documented firmware telemetry. The app needs camera and location permission. GPS/map functionality needs a location fix.

## Arduino Uno
Open `firmware/arduino/visionmate_uno.ino` in Arduino IDE. Install TinyGPSPlus, Adafruit MPU6050, and Adafruit Unified Sensor libraries. Review the wiring, UART conflict, level shifting, power and sensor calibration instructions in the specification before connecting hardware.
