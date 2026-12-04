#include <SoftwareSerial.h>
#include <TinyGPSPlus.h>
#include <Wire.h>
#include <Adafruit_MPU6050.h>
#include <Adafruit_Sensor.h>

// Prototype wiring is documented in docs/VISIONMATE_SPEC.md.
const uint8_t TRIG_PIN = 7, ECHO_PIN = 8, WATER_PIN = A0;
const int GPS_RX = 4, GPS_TX = 3; // GPS TX -> D4; GPS RX <- D3 (optional)
const int WATER_THRESHOLD = 600;  // MUST calibrate for your sensor/surface.
const unsigned long SAMPLE_MS = 500;
SoftwareSerial gpsSerial(GPS_RX, GPS_TX);
TinyGPSPlus gps;
Adafruit_MPU6050 mpu;
unsigned long lastSample = 0, lastFallMs = 0;
bool waterState = false;

long readDistanceCm() {
  digitalWrite(TRIG_PIN, LOW); delayMicroseconds(3);
  digitalWrite(TRIG_PIN, HIGH); delayMicroseconds(10); digitalWrite(TRIG_PIN, LOW);
  unsigned long duration = pulseIn(ECHO_PIN, HIGH, 25000UL);
  if (duration == 0) return -1;
  long cm = duration / 58;
  if (cm < 2 || cm > 400) return -1;
  return cm;
}

void setup() {
  pinMode(TRIG_PIN, OUTPUT); pinMode(ECHO_PIN, INPUT);
  pinMode(WATER_PIN, INPUT);
  Serial.begin(9600);       // HC-05 on D0/D1. Disconnect it while uploading.
  gpsSerial.begin(9600);
  Wire.begin();
  if (!mpu.begin()) { /* continue with range/GPS; no fall data */ }
  else { mpu.setAccelerometerRange(MPU6050_RANGE_8_G); mpu.setFilterBandwidth(MPU6050_BAND_21_HZ); }
}

void loop() {
  while (gpsSerial.available()) gps.encode(gpsSerial.read());
  if (millis() - lastSample < SAMPLE_MS) return;
  lastSample = millis();
  long cm = readDistanceCm();
  int rawWater = analogRead(WATER_PIN);
  bool wet = rawWater >= WATER_THRESHOLD; // Confirm sensor polarity during calibration.
  bool fall = false;
  sensors_event_t a, g, temp;
  if (mpu.getEvent(&a, &g, &temp)) {
    float magnitude = sqrt(a.acceleration.x*a.acceleration.x + a.acceleration.y*a.acceleration.y + a.acceleration.z*a.acceleration.z);
    // Deliberately conservative experimental impact heuristic; tune/test, not safety-rated.
    if (magnitude > 28.0f && millis() - lastFallMs > 30000UL) { fall = true; lastFallMs = millis(); }
  }
  bool obstacle = (cm > 0 && cm <= 100);
  Serial.print(F("{\"distance_cm\":")); Serial.print(cm);
  Serial.print(F(",\"water\":")); Serial.print(wet ? F("true") : F("false"));
  Serial.print(F(",\"fall\":")); Serial.print(fall ? F("true") : F("false"));
  Serial.print(F(",\"lat\":")); if (gps.location.isValid()) Serial.print(gps.location.lat(), 6); else Serial.print(F("null"));
  Serial.print(F(",\"lon\":")); if (gps.location.isValid()) Serial.print(gps.location.lng(), 6); else Serial.print(F("null"));
  Serial.print(F(",\"event\":\""));
  if (fall) Serial.print(F("FALL")); else if (obstacle) Serial.print(F("OBSTACLE")); else Serial.print(F("STATUS"));
  Serial.println(F("\"}"));
  waterState = wet; // state retained for future edge-triggered water alerts
}
