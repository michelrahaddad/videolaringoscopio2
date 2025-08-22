package com.bsafe.videolaryngoscope;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.wifi.WifiNetworkSpecifier;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

public class MainActivity extends AppCompatActivity {

    private static final String TAG = "MainActivity";
    private ConnectivityManager connectivityManager;
    private ConnectivityManager.NetworkCallback networkCallback;
    private Button connectButton;
    private TextView statusText;

    // CONFIGURAÇÃO CORRETA DA REDE
    private static final String WIFI_SSID = "Simple-a09f10fdc3fc"; // Nome correto da rede
    private static final String DEVICE_STATIC_IP = "192.168.100.1"; // IP correto do drone
    private static final int REQUEST_CODE_LOCATION_PERMISSION = 1;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.screen_connect);

        initializeViews();
        connectivityManager = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
    }

    private void initializeViews() {
        connectButton = findViewById(R.id.button_connect);
        statusText = findViewById(R.id.status_text);
        TextView wifiInfo = findViewById(R.id.wifi_info);
        TextView appVersion = findViewById(R.id.app_version);

        statusText.setText("Pronto para conectar");
        wifiInfo.setText("Rede: " + WIFI_SSID);

        try {
            String versionName = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            appVersion.setText("v" + versionName);
        } catch (PackageManager.NameNotFoundException e) {
            appVersion.setText("v1.0");
        }

        connectButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                checkAndRequestLocationPermission();
            }
        });
    }

    private void checkAndRequestLocationPermission() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.ACCESS_FINE_LOCATION}, REQUEST_CODE_LOCATION_PERMISSION);
        } else {
            initiateWifiConnection();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_CODE_LOCATION_PERMISSION) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                initiateWifiConnection();
            } else {
                Toast.makeText(this, "Permissão de localização é necessária.", Toast.LENGTH_LONG).show();
            }
        }
    }

    private void initiateWifiConnection() {
        statusText.setText("Conectando...");
        connectButton.setEnabled(false);
        Toast.makeText(this, "Conectando à rede: " + WIFI_SSID, Toast.LENGTH_SHORT).show();

        WifiNetworkSpecifier.Builder specifierBuilder = new WifiNetworkSpecifier.Builder().setSsid(WIFI_SSID);
        NetworkRequest networkRequest = new NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .setNetworkSpecifier(specifierBuilder.build())
                .build();

        networkCallback = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(@NonNull Network network) {
                super.onAvailable(network);
                Log.i(TAG, "Rede Wi-Fi do dispositivo conectada.");
                unregisterNetworkCallback();
                connectivityManager.bindProcessToNetwork(network);

                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        proceedToCameraActivity();
                    }
                });
            }

            @Override
            public void onUnavailable() {
                super.onUnavailable();
                Log.w(TAG, "Rede Wi-Fi indisponível.");
                unregisterNetworkCallback();
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        statusText.setText("Rede não encontrada");
                        connectButton.setEnabled(true);
                        Toast.makeText(MainActivity.this, "Rede " + WIFI_SSID + " não encontrada.", Toast.LENGTH_LONG).show();
                    }
                });
            }
        };
        connectivityManager.requestNetwork(networkRequest, networkCallback);
    }

    private void proceedToCameraActivity() {
        Toast.makeText(this, "Conectado!", Toast.LENGTH_SHORT).show();
        Intent intent = new Intent(MainActivity.this, CameraActivity.class);
        intent.putExtra("DEVICE_IP_ADDRESS", DEVICE_STATIC_IP);
        startActivity(intent);
        finish();
    }

    private void unregisterNetworkCallback() {
        if (connectivityManager != null && networkCallback != null) {
            try {
                connectivityManager.unregisterNetworkCallback(networkCallback);
                networkCallback = null;
            } catch (Exception e) {
                Log.w(TAG, "Erro ao desregistrar callback de rede: " + e.getMessage());
            }
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        unregisterNetworkCallback();
    }
}