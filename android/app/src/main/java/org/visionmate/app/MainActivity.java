package org.visionmate.app;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.ComponentActivity;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.label.ImageLabel;
import com.google.mlkit.vision.label.ImageLabeling;
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Safety-focused prototype: camera labels and alerts are informational, not a certified mobility aid. */
public class MainActivity extends ComponentActivity implements SensorEventListener {
    private static final int REQUEST_PERMISSIONS = 41;
    private static final UUID SPP_UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");
    private final ExecutorService cameraExecutor = Executors.newSingleThreadExecutor();
    private TextView status, locationText, objectText, linkText;
    private EditText contacts, bluetoothAddress;
    private PreviewView previewView;
    private Location lastLocation;
    private TextToSpeech tts;
    private SensorManager sensorManager;
    private long freeFallAt = 0;
    private boolean fallAlertPending = false;
    private BluetoothSocket socket;
    private volatile boolean reading = false;
    private long lastLabelAt = 0;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        tts = new TextToSpeech(this, result -> { if (result == TextToSpeech.SUCCESS) tts.setLanguage(Locale.getDefault()); });
        sensorManager = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        buildUi();
        requestNeededPermissions();
        startLocation();
        Sensor accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        if (accelerometer != null) sensorManager.registerListener(this, accelerometer, SensorManager.SENSOR_DELAY_NORMAL);
        startCamera();
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setPadding(20, 20, 20, 20); root.setBackgroundColor(0xff101b2a);
        android.widget.ScrollView scroll = new android.widget.ScrollView(this); scroll.addView(root);
        TextView title = text("VisionMate · Assistive mobility", 24); root.addView(title);
        root.addView(text("Prototype — keep using your cane and usual safety practices. Camera labels and fall alerts can be wrong.", 14));
        status = text("Starting sensors…", 16); root.addView(status);
        locationText = text("Location: waiting for permission/GPS", 15); root.addView(locationText);
        Button gps = button("Update location / open map"); gps.setOnClickListener(v -> { startLocation(); openMap(); }); root.addView(gps);
        contacts = new EditText(this); contacts.setHint("Family phone numbers, comma separated (include country code)"); contacts.setTextSize(15); root.addView(contacts, matchWrap());
        Button sos = button("SOS — prepare SMS (review before sending)"); sos.setOnClickListener(v -> prepareSms("Manual SOS: I need assistance.")); root.addView(sos);
        previewView = new PreviewView(this); root.addView(previewView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(260)));
        objectText = text("Camera labels: initializing. Specific hazards require a trained model.", 15); root.addView(objectText);
        Button speak = button("Speak current status"); speak.setOnClickListener(v -> say(status.getText().toString()+". "+objectText.getText().toString())); root.addView(speak);
        bluetoothAddress = new EditText(this); bluetoothAddress.setHint("Paired HC-05 Bluetooth address (e.g. 98:D3:31:...) "); bluetoothAddress.setTextSize(15); root.addView(bluetoothAddress, matchWrap());
        Button connect = button("Connect Arduino (HC-05)"); connect.setOnClickListener(v -> connectArduino()); root.addView(connect);
        linkText = text("Arduino: not connected", 15); root.addView(linkText);
        TextView note = text("Fall detection only prompts you to review an SOS. No message is sent without your action. Camera classification is general-purpose; do not rely on it for potholes, water, vehicles, or rods until a validated custom model is installed.", 13); root.addView(note);
        setContentView(scroll);
    }

    private TextView text(String value, int size) { TextView t = new TextView(this); t.setText(value); t.setTextColor(0xfff0f5fa); t.setTextSize(size); t.setPadding(0, 9, 0, 9); return t; }
    private Button button(String value) { Button b = new Button(this); b.setText(value); return b; }
    private LinearLayout.LayoutParams matchWrap() { return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT); }
    private int dp(int value) { return (int)(value * getResources().getDisplayMetrics().density); }

    private void requestNeededPermissions() {
        java.util.ArrayList<String> missing = new java.util.ArrayList<>();
        for (String p : new String[]{Manifest.permission.CAMERA, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION})
            if (ContextCompat.checkSelfPermission(this, p) != PackageManager.PERMISSION_GRANTED) missing.add(p);
        if (android.os.Build.VERSION.SDK_INT >= 31 && ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) missing.add(Manifest.permission.BLUETOOTH_CONNECT);
        if (!missing.isEmpty()) ActivityCompat.requestPermissions(this, missing.toArray(new String[0]), REQUEST_PERMISSIONS);
    }

    private void startLocation() {
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED && ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) return;
        LocationManager lm = (LocationManager)getSystemService(LOCATION_SERVICE);
        try {
            Location last = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER); if (last == null) last = lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER);
            if (last != null) updateLocation(last);
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 3000, 5, new LocationListener() {
                @Override public void onLocationChanged(Location location) { runOnUiThread(() -> updateLocation(location)); }
                @Override public void onProviderEnabled(String provider) {}
                @Override public void onProviderDisabled(String provider) { runOnUiThread(() -> locationText.setText("Location unavailable — enable GPS")); }
                @Override public void onStatusChanged(String provider, int s, Bundle extras) {}
            });
        } catch (SecurityException e) { locationText.setText("Location permission denied"); }
    }
    private void updateLocation(Location l) { lastLocation = l; locationText.setText(String.format(Locale.US, "Phone GPS: %.6f, %.6f (±%.0f m)", l.getLatitude(), l.getLongitude(), l.getAccuracy())); }
    private void openMap() {
        if (lastLocation == null) { Toast.makeText(this, "Waiting for a GPS fix", Toast.LENGTH_SHORT).show(); return; }
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse("geo:"+lastLocation.getLatitude()+","+lastLocation.getLongitude()+"?q="+lastLocation.getLatitude()+","+lastLocation.getLongitude()+"(VisionMate)"));
        if (i.resolveActivity(getPackageManager()) != null) startActivity(i);
    }

    private void prepareSms(String prefix) {
        String raw = contacts.getText().toString().trim();
        if (raw.isEmpty()) { Toast.makeText(this, "Add a family number first", Toast.LENGTH_LONG).show(); return; }
        String recipients = raw.replaceAll("\\s+", "");
        String body = prefix + (lastLocation == null ? " Location unavailable." : String.format(Locale.US, " Location: https://maps.google.com/?q=%.6f,%.6f", lastLocation.getLatitude(), lastLocation.getLongitude()));
        Intent intent = new Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", recipients, null)); intent.putExtra("sms_body", body);
        try { startActivity(intent); } catch (Exception e) { Toast.makeText(this, "No SMS app is available", Toast.LENGTH_LONG).show(); }
    }

    private void startCamera() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return;
        ProcessCameraProvider.getInstance(this).addListener(() -> {
            try {
                ProcessCameraProvider provider = ProcessCameraProvider.getInstance(this).get();
                Preview preview = new Preview.Builder().build(); preview.setSurfaceProvider(previewView.getSurfaceProvider());
                ImageAnalysis analysis = new ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build();
                analysis.setAnalyzer(cameraExecutor, this::labelFrame);
                provider.unbindAll(); provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis);
            } catch (Exception e) { runOnUiThread(() -> objectText.setText("Camera unavailable: "+e.getMessage())); }
        }, ContextCompat.getMainExecutor(this));
    }
    private void labelFrame(ImageProxy proxy) {
        if (proxy.getImage() == null || System.currentTimeMillis()-lastLabelAt < 700) { proxy.close(); return; }
        lastLabelAt = System.currentTimeMillis();
        InputImage image = InputImage.fromMediaImage(proxy.getImage(), proxy.getImageInfo().getRotationDegrees());
        ImageLabeling.getClient(new ImageLabelerOptions.Builder().setConfidenceThreshold(0.65f).build()).process(image)
          .addOnSuccessListener(labels -> {
              StringBuilder b = new StringBuilder("General image labels (not hazard-certified): ");
              int count = 0; for (ImageLabel label : labels) { if (count++ == 3) break; if (count > 1) b.append(", "); b.append(label.getText()).append(" ").append(Math.round(label.getConfidence()*100)).append("%"); }
              if (count == 0) b.append("no confident label");
              String result = b.toString(); runOnUiThread(() -> objectText.setText(result));
          }).addOnFailureListener(err -> runOnUiThread(() -> objectText.setText("Image labeling unavailable")))
          .addOnCompleteListener(task -> proxy.close());
    }

    private void connectArduino() {
        if (android.os.Build.VERSION.SDK_INT >= 31 && ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) { requestNeededPermissions(); return; }
        String address = bluetoothAddress.getText().toString().trim();
        if (!BluetoothAdapter.checkBluetoothAddress(address)) { Toast.makeText(this, "Enter the paired HC-05 MAC address", Toast.LENGTH_LONG).show(); return; }
        new Thread(() -> {
            try {
                BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter(); if (adapter == null || !adapter.isEnabled()) throw new Exception("Enable Bluetooth first");
                BluetoothDevice device = adapter.getRemoteDevice(address); socket = device.createRfcommSocketToServiceRecord(SPP_UUID); adapter.cancelDiscovery(); socket.connect(); reading = true;
                runOnUiThread(() -> linkText.setText("Arduino connected — listening for telemetry"));
                BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream())); String line;
                while (reading && (line = in.readLine()) != null) { final String data = line; runOnUiThread(() -> handleTelemetry(data)); }
            } catch (Exception e) { runOnUiThread(() -> linkText.setText("Arduino connection failed: "+e.getMessage())); closeSocket(); }
        }, "visionmate-bluetooth").start();
    }
    private void handleTelemetry(String line) {
        // Firmware sends newline-delimited JSON; keep display conservative and never infer a class from distance alone.
        if (line.contains("\"event\":\"FALL\"")) { status.setText("Possible fall detected by stick — review SOS"); say("Possible fall detected. Please check the user."); prepareSms("Possible fall detected by VisionMate. Please check on me."); }
        else if (line.contains("\"water\":true")) { status.setText("Water sensor alert from stick — verify surroundings"); say("Possible water ahead. Verify carefully."); }
        else if (line.contains("\"event\":\"OBSTACLE\"")) { status.setText("Obstacle detected by stick — verify path"); }
        else { linkText.setText("Arduino: "+line); }
    }
    private void closeSocket() { reading = false; try { if (socket != null) socket.close(); } catch (Exception ignored) {} }
    private void say(String words) { if (tts != null) tts.speak(words, TextToSpeech.QUEUE_FLUSH, null, "visionmate"); }

    @Override public void onSensorChanged(SensorEvent event) {
        if (event.sensor.getType() != Sensor.TYPE_ACCELEROMETER) return;
        float g = (float)(Math.sqrt(event.values[0]*event.values[0] + event.values[1]*event.values[1] + event.values[2]*event.values[2]) / SensorManager.GRAVITY_EARTH);
        long now = System.currentTimeMillis();
        if (g < 0.45f) freeFallAt = now;
        if (!fallAlertPending && freeFallAt != 0 && now - freeFallAt < 1500 && g > 2.8f) {
            fallAlertPending = true; status.setText("Possible fall — tap SOS to review a message"); say("Possible fall detected. Tap SOS to contact your family.");
            Toast.makeText(this, "Possible fall. Review and send an SOS if needed.", Toast.LENGTH_LONG).show();
            new android.os.Handler(getMainLooper()).postDelayed(() -> fallAlertPending = false, 30000);
        }
    }
    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}
    @Override protected void onResume() { super.onResume(); if (sensorManager != null) { Sensor s = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER); if (s != null) sensorManager.registerListener(this, s, SensorManager.SENSOR_DELAY_NORMAL); } }
    @Override protected void onPause() { super.onPause(); if (sensorManager != null) sensorManager.unregisterListener(this); }
    @Override protected void onDestroy() { super.onDestroy(); closeSocket(); cameraExecutor.shutdown(); if (tts != null) tts.shutdown(); }
}
