package com.cmu.showmylocation;

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.Location;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.LocationServices;
import com.google.android.gms.maps.CameraUpdateFactory;
import com.google.android.gms.maps.GoogleMap;
import com.google.android.gms.maps.OnMapReadyCallback;
import com.google.android.gms.maps.SupportMapFragment;
import com.google.android.gms.maps.model.BitmapDescriptorFactory;
import com.google.android.gms.maps.model.LatLng;
import com.google.android.gms.maps.model.Marker;
import com.google.android.gms.maps.model.MarkerOptions;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

public class MainActivity extends AppCompatActivity implements OnMapReadyCallback,
        GoogleMap.OnMapClickListener, GoogleMap.OnMarkerClickListener {

    private GoogleMap mMap;
    private FusedLocationProviderClient fusedLocationClient;
    private TextView tvMarkerCount;
    private final ArrayList<Marker> markerList = new ArrayList<>();
    private final Map<Marker, String[]> markerInfoMap = new HashMap<>();
    private Marker currentLocationMarker = null;
    private Location currentLocation;

    private static final String PREFS_NAME = "PinsData";
    private static final String KEY_PINS = "SavedPins";

    private final ActivityResultLauncher<String> requestLocationPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), isGranted -> {
                if (isGranted) enableMyLocation();
                else Toast.makeText(this, "Location permission denied.", Toast.LENGTH_SHORT).show();
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        tvMarkerCount = findViewById(R.id.tvMarkerCount);
        findViewById(R.id.btnClear).setOnClickListener(v -> clearAllPins());
        findViewById(R.id.btnListPins).setOnClickListener(v -> showAllPinsList());

        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this);

        SupportMapFragment mapFragment = (SupportMapFragment) getSupportFragmentManager()
                .findFragmentById(R.id.map_fragment);
        if (mapFragment != null) mapFragment.getMapAsync(this);

        updateMarkerCount();
    }

    @Override
    public void onMapReady(GoogleMap googleMap) {
        mMap = googleMap;
        mMap.setMapType(GoogleMap.MAP_TYPE_SATELLITE);
        mMap.setOnMapClickListener(this);
        mMap.setOnMarkerClickListener(this);
        enableMyLocation();
        loadPinsFromStorage();
    }

    private void enableMyLocation() {
        if (mMap == null) return;
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED) {
            mMap.setMyLocationEnabled(true);
            fusedLocationClient.getLastLocation().addOnSuccessListener(this, location -> {
                if (location != null) {
                    currentLocation = location;
                    LatLng myLatLng = new LatLng(location.getLatitude(), location.getLongitude());
                    mMap.animateCamera(CameraUpdateFactory.newLatLngZoom(myLatLng, 15f));
                    addOrUpdateCurrentLocationMarker(myLatLng);
                }
            });
        } else {
            requestLocationPermissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION);
        }
    }

    private void addOrUpdateCurrentLocationMarker(LatLng latLng) {
        if (currentLocationMarker == null) {
            currentLocationMarker = mMap.addMarker(new MarkerOptions()
                    .position(latLng)
                    .title("Current Location")
                    .icon(BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_AZURE))
                    .snippet("This is your current location"));
        } else {
            currentLocationMarker.setPosition(latLng);
        }
    }

    @Override
    public void onMapClick(LatLng latLng) {
        showAddMarkerDialog(latLng);
    }

    private String convertToDMS(double coord, boolean isLatitude) {
        String direction = coord >= 0 ? (isLatitude ? "N" : "E") : (isLatitude ? "S" : "W");
        coord = Math.abs(coord);
        int degrees = (int) coord;
        double minutesFull = (coord - degrees) * 60;
        int minutes = (int) minutesFull;
        double seconds = (minutesFull - minutes) * 60;
        return String.format(Locale.US, "%d°%02d'%04.1f\"%s", degrees, minutes, seconds, direction);
    }

    private String getFormattedLocationInfo(String name, double latitude, double longitude, double distanceMeters) {
        String latStr = convertToDMS(latitude, true);
        String lngStr = convertToDMS(longitude, false);
        double distanceKm = distanceMeters / 1000.0;
        return String.format(Locale.US,
                "%s\nLocation: %s %s\nDistance: %.2f km",
                name, latStr, lngStr, distanceKm
        );
    }

    private void showAddMarkerDialog(LatLng latLng) {
        View dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_add_marker, null);
        EditText etName = dialogView.findViewById(R.id.etMarkerName);

        new AlertDialog.Builder(this)
                .setTitle("Add Pin")
                .setView(dialogView)
                .setPositiveButton("Add", (dialog, which) -> {
                    String name = etName.getText().toString().trim();
                    if (name.isEmpty()) name = "Unnamed Pin";

                    Marker marker = mMap.addMarker(new MarkerOptions()
                            .position(latLng)
                            .title(name)
                            .snippet(""));

                    if (marker != null) {
                        markerList.add(marker);
                        markerInfoMap.put(marker, new String[]{name});
                        savePinsToStorage();
                        updateMarkerCount();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    @Override
    public boolean onMarkerClick(@NonNull Marker marker) {
        marker.showInfoWindow();
        String name;
        LatLng pos = marker.getPosition();
        double distance = 0;

        if (marker.equals(currentLocationMarker)) {
            name = "Current Location";
        } else {
            String[] info = markerInfoMap.get(marker);
            name = info != null ? info[0] : marker.getTitle();
        }

        if (currentLocation != null) {
            Location pinLocation = new Location("");
            pinLocation.setLatitude(pos.latitude);
            pinLocation.setLongitude(pos.longitude);
            distance = currentLocation.distanceTo(pinLocation);
        }

        String message = getFormattedLocationInfo(name, pos.latitude, pos.longitude, distance);

        new AlertDialog.Builder(this)
                .setTitle(name)
                .setMessage(message)
                .setNegativeButton(marker.equals(currentLocationMarker) ? null : "Delete", (dialog, which) -> {
                    if (!marker.equals(currentLocationMarker)) {
                        marker.remove();
                        markerInfoMap.remove(marker);
                        markerList.remove(marker);
                        savePinsToStorage();
                        updateMarkerCount();
                    }
                })
                .setNeutralButton("Close", null)
                .show();
        return true;
    }

    private void updateMarkerCount() {
        int count = markerList.size() + (currentLocationMarker != null ? 1 : 0);
        if (tvMarkerCount != null)
            tvMarkerCount.setText("Pins: " + count);
    }

    private void clearAllPins() {
        for (Marker marker : markerList) {
            marker.remove();
        }
        markerList.clear();
        markerInfoMap.clear();
        savePinsToStorage();
        updateMarkerCount();
    }

    // -------- THE FIXED FUNCTION --------
    private void showAllPinsList() {
        ArrayList<String> displayList = new ArrayList<>();
        ArrayList<Marker> dialogPinMarkers = new ArrayList<>();

        // Current Location
        if (currentLocationMarker != null && currentLocation != null) {
            displayList.add(" < ------------------------------ Current Location --------------------------------- > ");
            displayList.add(getFormattedLocationInfo(
                    "My Location",
                    currentLocation.getLatitude(),
                    currentLocation.getLongitude(),
                    0
            ));
        }

        displayList.add(" < ------------------------------------- Pin Location ---------------------------------- > ");

        // --- Pin Locations, and build a parallel list for selection ---
        for (int i = 0; i < markerList.size(); i++) {
            Marker m = markerList.get(i);
            String[] info = markerInfoMap.get(m);
            double distance = 0;
            if (currentLocation != null) {
                Location pinLoc = new Location("");
                pinLoc.setLatitude(m.getPosition().latitude);
                pinLoc.setLongitude(m.getPosition().longitude);
                distance = currentLocation.distanceTo(pinLoc);
            }
            displayList.add(getFormattedLocationInfo(
                    info[0], m.getPosition().latitude, m.getPosition().longitude, distance
            ));
            dialogPinMarkers.add(m); // add each marker in same order
        }

        if (dialogPinMarkers.isEmpty()) {
            Toast.makeText(this, "No pins added yet!", Toast.LENGTH_SHORT).show();
            return;
        }

        displayList.add(" < ------------------------------------------------------------------------------------------ > ");

        ListView listView = new ListView(this);
        listView.setAdapter(new ArrayAdapter<>(this,
                android.R.layout.simple_list_item_1, displayList));

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Locations:")
                .setView(listView)
                .setPositiveButton("Close", null)
                .create();

        // HEADERS: "current" at index 0 and 1 (if enabled), "Pin Location" at index 2 (always), then pins...
        int pinSectionStart = displayList.indexOf(" < ------------------------------------- Pin Location ---------------------------------- > ") + 1;

        listView.setOnItemClickListener((AdapterView<?> parent, View view, int position, long id) -> {
            // Current location logic (if present, it's always at index 1)
            if (currentLocationMarker != null && position == 1) {
                mMap.animateCamera(CameraUpdateFactory.newLatLngZoom(currentLocationMarker.getPosition(), 18f));
                currentLocationMarker.showInfoWindow();
                // Pins: position - pinSectionStart aligns with dialogPinMarkers index
            } else if (position >= pinSectionStart && position < pinSectionStart + dialogPinMarkers.size()) {
                int pinIndex = position - pinSectionStart;
                Marker selectedMarker = dialogPinMarkers.get(pinIndex);
                LatLng pos = selectedMarker.getPosition();
                mMap.animateCamera(CameraUpdateFactory.newLatLngZoom(pos, 18f));
                selectedMarker.showInfoWindow();
            }
            dialog.dismiss();
        });

        dialog.show();
    }
    // -------- END FIXED FUNCTION --------

    private void savePinsToStorage() {
        ArrayList<PinData> pins = new ArrayList<>();
        for (Marker m : markerList) {
            pins.add(new PinData(m.getPosition().latitude, m.getPosition().longitude, m.getTitle()));
        }

        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_PINS, new Gson().toJson(pins))
                .apply();
    }

    private void loadPinsFromStorage() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String json = prefs.getString(KEY_PINS, null);
        if (json == null) return;

        Type type = new TypeToken<ArrayList<PinData>>() {}.getType();
        ArrayList<PinData> savedPins = new Gson().fromJson(json, type);

        if (savedPins != null) {
            for (PinData pin : savedPins) {
                LatLng pos = new LatLng(pin.latitude, pin.longitude);
                Marker marker = mMap.addMarker(new MarkerOptions()
                        .position(pos)
                        .title(pin.name)
                        .snippet(""));
                if (marker != null) {
                    markerList.add(marker);
                    markerInfoMap.put(marker, new String[]{pin.name});
                }
            }
        }

        updateMarkerCount();
    }

    static class PinData {
        double latitude, longitude;
        String name;

        PinData(double lat, double lng, String name) {
            this.latitude = lat;
            this.longitude = lng;
            this.name = name;
        }
    }
}
