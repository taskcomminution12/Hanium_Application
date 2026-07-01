package org.mcsmtp.vision;

import static android.content.Context.SENSOR_SERVICE;
import static androidx.core.content.ContextCompat.getSystemService;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.hardware.GeomagneticField;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Build;
import android.util.Log;

import android.location.Location;

import androidx.annotation.RequiresApi;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;

import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.LocationServices;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public class SensorController implements SensorEventListener {

    private final SensorManager sensorManager;
    private final Sensor linearAccel;
    private final Sensor step;
    private final Sensor rotationVector;
    private float declination = 0f;
    private FusedLocationProviderClient fusedLocationClient;
    private WebSocketManager webSocketManager;
    private int magAccuracy = 0;

    private void checkPermission(AppCompatActivity context) {
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(
                    context.getPackageName(),
                    PackageManager.GET_PERMISSIONS);
            if (info.requestedPermissions == null) return;

            List<String> needed = new ArrayList<>();
            for (String permission : info.requestedPermissions) {
                if (ActivityCompat.checkSelfPermission(context, permission)
                        != PackageManager.PERMISSION_GRANTED) {
                    needed.add(permission);   // 일단 모으기만
                }
            }

            if (!needed.isEmpty()) {
                ActivityCompat.requestPermissions(context,
                        needed.toArray(new String[0]), 1000);   // 한 번에 요청
            }
        } catch (PackageManager.NameNotFoundException e) {
            Log.d("PermissionCheck", "패키지 정보 없음");
        }
    }

    @RequiresApi(api = Build.VERSION_CODES.Q)
    public SensorController(AppCompatActivity context) {
        sensorManager = (SensorManager) context.getSystemService(SENSOR_SERVICE);

        linearAccel = sensorManager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION);
        step = sensorManager.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR);
        rotationVector = sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR);

        fusedLocationClient = LocationServices.getFusedLocationProviderClient(context);
        updateDeclination(context);

//        if (ActivityCompat.checkSelfPermission(context, Manifest.permission.ACTIVITY_RECOGNITION)
//                != PackageManager.PERMISSION_GRANTED) {
//            Log.d("decl", "권한 없음 → return");   // ★
//            ActivityCompat.requestPermissions(context,
//                    new String[]{Manifest.permission.ACTIVITY_RECOGNITION}, 1002);
//            return;
//        }

        if(linearAccel == null) {
            Log.d("linearSensor", "선형 가속도 센서 초기화 실패");
        }
        if(step == null) {
            Log.d("Sensor", "자이로스코프 센서 초기화 실패");
        }
        if(rotationVector == null) {
            Log.d("Sensor", "로테이션 벡터 센서 초기화 실패");
        }

        webSocketManager = new WebSocketManager("ws://192.168.1.48:8080/ws");
        webSocketManager.connect();
    }

    private void updateDeclination(AppCompatActivity context) {
        if (ActivityCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            Log.d("decl", "권한 없음 → return");   // ★
            ActivityCompat.requestPermissions(context,
                    new String[]{Manifest.permission.ACCESS_FINE_LOCATION}, 1001);
            return;
        }

        Log.d("decl", "권한 있음 → 위치 요청");   // ★
        fusedLocationClient.getLastLocation().addOnSuccessListener(location -> {
            if (location != null) {
                Log.d("decl", "위치 받음");   // ★
                GeomagneticField geoField = new GeomagneticField(
                        (float) location.getLatitude(),
                        (float) location.getLongitude(),
                        (float) location.getAltitude(),
                        System.currentTimeMillis());
                declination = geoField.getDeclination();
                Log.d("decl", "편각 = " + declination);   // ★
            } else {
                Log.d("decl", "위치가 null");   // ★
            }
        });
    }

    public void start() {
        if (linearAccel != null) {
            sensorManager.registerListener(this, linearAccel, SensorManager.SENSOR_DELAY_GAME);
        }
        if (step != null) {
            sensorManager.registerListener(this, step, SensorManager.SENSOR_DELAY_GAME);
        }
        if (rotationVector != null) {
            sensorManager.registerListener(this, rotationVector, SensorManager.SENSOR_DELAY_FASTEST);
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
        magAccuracy = accuracy;
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        switch (event.sensor.getType()) {
            case Sensor.TYPE_LINEAR_ACCELERATION:
                String res = "x = " + event.values[0] + ", y = " + event.values[1] + ", z = " + event.values[2];
                Log.d("linearSensor", res);

                HashMap<String, Object> m = new HashMap<>();
                m.put("x", event.values[0]);
                m.put("y", event.values[1]);
                m.put("z", event.values[2]);
                webSocketManager.send("linear_acceleration", m);

                break;
            case Sensor.TYPE_STEP_DETECTOR:
                HashMap<String, Object> m3 = new HashMap<>();
                m3.put("step", event.values[0]);
                Log.d("step", event.values[0]+"");
                webSocketManager.send("step_detector", m3);
                break;
            case Sensor.TYPE_GAME_ROTATION_VECTOR:
                float[] rotationMatrix = new float[9];
                SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values);

                float[] orientation = new float[3];
                SensorManager.getOrientation(rotationMatrix, orientation);

                float azimuth = orientation[0];
                float azimuthDeg = (float) Math.toDegrees(azimuth);
                //float bearing = (azimuthDeg + declination + 360) % 360;
                float bearing = (azimuthDeg + 360) % 360;

                HashMap<String, Object> m2 = new HashMap<>();
                m2.put("bearing", bearing);
                m2.put("accuracy", magAccuracy);
                m2.put("rotateX", (float) Math.toDegrees(orientation[1])); //앞뒤로 기울이기
                m2.put("rotateY", (float) Math.toDegrees(orientation[2])); //좌우
                webSocketManager.send("rotation_vector", m2);

                Log.d("direction", bearing+"");
                Log.d("declination", "편각 = " + declination);
                break;
        }
    }
}
