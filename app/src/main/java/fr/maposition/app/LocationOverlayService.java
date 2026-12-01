package fr.maposition.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import org.json.JSONArray;
import org.json.JSONObject;
import android.graphics.PixelFormat;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.WindowManager;
import android.widget.TextView;

import java.io.File;
import java.util.Locale;

public class LocationOverlayService extends Service implements LocationListener {

    private static final String CHANNEL_ID = "maposition_location";
    private WindowManager windowManager;
    private TextView bubble;
    private LocationManager locationManager;
private File routesDatabaseFile;
    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();

        Notification notification;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            notification = new Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("Ma Position")
                .setContentText("Localisation active")
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .build();
        } else {
            notification = new Notification.Builder(this)
                .setContentTitle("Ma Position")
                .setContentText("Localisation active")
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .build();
        }

        startForeground(1, notification);
        showBubble();
        startLocationUpdates();
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                "Localisation Ma Position",
                NotificationManager.IMPORTANCE_LOW
            );
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE))
                .createNotificationChannel(channel);
        }
    }

    private void showBubble() {
        if (!Settings.canDrawOverlays(this)) {
            stopSelf();
            return;
        }

        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        bubble = new TextView(this);
        bubble.setText("Recherche de votre position…");
        bubble.setTextColor(0xFFFFFFFF);
        bubble.setTextSize(16);
        bubble.setPadding(22, 16, 22, 16);
        bubble.setBackgroundColor(0xEE203040);
        bubble.setGravity(Gravity.CENTER);

        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
            ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            : WindowManager.LayoutParams.TYPE_PHONE;

        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        );

        params.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        params.y = 80;

        try {
            windowManager.addView(bubble, params);

            bubble.setOnTouchListener(new android.view.View.OnTouchListener() {
                private int startX, startY;
                private float touchX, touchY;

                @Override
                public boolean onTouch(android.view.View view, MotionEvent event) {
                    if (event.getAction() == MotionEvent.ACTION_DOWN) {
                        startX = params.x;
                        startY = params.y;
                        touchX = event.getRawX();
                        touchY = event.getRawY();
                        return true;
                    } else if (event.getAction() == MotionEvent.ACTION_MOVE) {
                        params.x = startX + (int) (event.getRawX() - touchX);
                        params.y = startY + (int) (event.getRawY() - touchY);
                        try {
                            windowManager.updateViewLayout(bubble, params);
                        } catch (Exception ignored) { }
                        return true;
                    }
                    return true;
                }
            });
        } catch (Exception e) {
            stopSelf();
        }
    }

    private void startLocationUpdates() {
        try {
            locationManager = (LocationManager) getSystemService(Context.LOCATION_SERVICE);

            if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)
                    == android.content.pm.PackageManager.PERMISSION_GRANTED) {

                locationManager.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER, 5000L, 10f, this
                );

                Location last = locationManager.getLastKnownLocation(
                    LocationManager.GPS_PROVIDER
                );

                if (last != null) onLocationChanged(last);
            }
        } catch (Exception e) {
            setBubbleText("GPS indisponible");
        }
    }

    @Override
    public void onLocationChanged(Location location) {
        new Thread(() -> {
            String result = findAddress(location);
            new android.os.Handler(getMainLooper()).post(
                () -> setBubbleText(result)
            );
        }).start();
    }
private String findRoad(Location location) {
     File file = MainActivity.getRoutesDatabaseFile(this);

    if (file == null || !file.exists()) {
        return null;
    }

    SQLiteDatabase database = null;
    Cursor cursor = null;

    try {
        database = SQLiteDatabase.openDatabase(
            file.getAbsolutePath(),
            null,
            SQLiteDatabase.OPEN_READONLY
        );

        double lat = location.getLatitude();
        double lon = location.getLongitude();

        double x = 6378137.0 * Math.toRadians(lon);
        double y = 6378137.0 * Math.log(
            Math.tan(Math.PI / 4.0 + Math.toRadians(lat) / 2.0)
        );

        cursor = database.rawQuery(
            "SELECT name, ref, geom FROM routes",
            null
        );

        double bestDistance = Double.MAX_VALUE;
        String bestRoad = null;

        while (cursor.moveToNext()) {
            String name = cursor.getString(0);
            String ref = cursor.getString(1);
            String geom = cursor.getString(2);

            if (geom == null) continue;

            String[] points = geom
                .replace("LINESTRING (", "")
                .replace(")", "")
                .split(",");

            for (String point : points) {
                String[] coordinates = point.trim().split("\\s+");
                if (coordinates.length < 2) continue;

                double rx = Double.parseDouble(coordinates[0]);
                double ry = Double.parseDouble(coordinates[1]);

                double distance = Math.hypot(x - rx, y - ry);

                if (distance < bestDistance) {
                    bestDistance = distance;
                    bestRoad = (ref != null && !ref.isEmpty())
                        ? ref
                        : name;
                }
            }
        }

        if (bestDistance <= 100 && bestRoad != null) {
            return bestRoad;
        }

        return null;

    } catch (Exception e) {
        return null;
    } finally {
        if (cursor != null) cursor.close();
        if (database != null) database.close();
    }
}
   

private String findAddress(Location location) {
    File databaseFile = MainActivity.getCommunesDatabaseFile(this);

    if (databaseFile == null || !databaseFile.exists()) {
        return "Base communes introuvable";
    }

    SQLiteDatabase database = null;
    Cursor cursor = null;

    try {
        database = SQLiteDatabase.openDatabase(
            databaseFile.getAbsolutePath(),
            null,
            SQLiteDatabase.OPEN_READONLY
        );

        double latitude = location.getLatitude();
        double longitude = location.getLongitude();

        cursor = database.rawQuery(
            "SELECT c.nom, c.geometrie FROM limites l " +
            "JOIN communes c ON c.id = l.id " +
            "WHERE l.min_lon <= ? AND l.max_lon >= ? " +
            "AND l.min_lat <= ? AND l.max_lat >= ?",
            new String[] {
                String.valueOf(longitude),
                String.valueOf(longitude),
                String.valueOf(latitude),
                String.valueOf(latitude)
            }
        );

        while (cursor.moveToNext()) {
            String nom = cursor.getString(0);
            JSONObject geometrie = new JSONObject(cursor.getString(1));
            String type = geometrie.getString("type");
            JSONArray coords = geometrie.getJSONArray("coordinates");

            if (type.equals("Polygon")) {
                if (communeContient(latitude, longitude, coords)) {
                    return nom;
                }
            }

            if (type.equals("MultiPolygon")) {
                for (int i = 0; i < coords.length(); i++) {
                    if (communeContient(latitude, longitude,
                            coords.getJSONArray(i))) {
                        return nom;
                    }
                }
            }
        }

        return "Commune introuvable";

    } catch (Exception e) {
        return "Erreur base communes";
    } finally {
        if (cursor != null) cursor.close();
        if (database != null) database.close();
    }
}

private boolean communeContient(double lat, double lon, JSONArray rings)
        throws Exception {

    if (!pointDansAnneau(lat, lon, rings.getJSONArray(0))) {
        return false;
    }

    for (int i = 1; i < rings.length(); i++) {
        if (pointDansAnneau(lat, lon, rings.getJSONArray(i))) {
            return false;
        }
    }

    return true;
}

private boolean pointDansAnneau(double lat, double lon, JSONArray ring)
        throws Exception {

    boolean inside = false;

    for (int i = 0, j = ring.length() - 1; i < ring.length(); j = i++) {
        JSONArray p1 = ring.getJSONArray(i);
        JSONArray p2 = ring.getJSONArray(j);

        double x1 = p1.getDouble(0);
        double y1 = p1.getDouble(1);
        double x2 = p2.getDouble(0);
        double y2 = p2.getDouble(1);

        if ((y1 > lat) != (y2 > lat) &&
            lon < (x2 - x1) * (lat - y1) / (y2 - y1) + x1) {
            inside = !inside;
        }
    }

    return inside;
}
  private void setBubbleText(String value) {
    if (bubble != null) bubble.setText(value);
}

    @Override
    public void onDestroy() {
        if (locationManager != null) {
            try {
                locationManager.removeUpdates(this);
            } catch (Exception ignored) { }
        }

        if (windowManager != null && bubble != null) {
            try {
                windowManager.removeView(bubble);
            } catch (Exception ignored) { }
        }

        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
