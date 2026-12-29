package io.github.legion2.badge_dashboard

import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {
    private val requestPermissionsLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { _ ->
            updateBluetoothAllowed()
        }

    private var bluetoothAllowed by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle =
                SystemBarStyle.auto(
                    Color.TRANSPARENT,
                    Color.TRANSPARENT,
                ),
            navigationBarStyle =
                SystemBarStyle.auto(
                    Color.TRANSPARENT,
                    Color.TRANSPARENT,
                ),
        )
        super.onCreate(savedInstanceState)
        updateBluetoothAllowed()
        if (!bluetoothAllowed && savedInstanceState == null) {
            requestBluetoothPermissions()
        }
        setContent {
            // App scans and starts the foreground service right away, and Android
            // ends the process if that happens without the Bluetooth permissions
            if (bluetoothAllowed) {
                App()
            } else {
                BluetoothPermissionScreen(
                    onAllow = ::requestBluetoothPermissions,
                    onOpenSettings = ::openAppSettings,
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // The permission may have been changed in the system settings meanwhile
        updateBluetoothAllowed()
    }

    private fun updateBluetoothAllowed() {
        bluetoothAllowed =
            requiredBluetoothPermissions().all { perm ->
                ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED
            }
    }

    private fun requestBluetoothPermissions() {
        requestPermissionsLauncher.launch(requiredBluetoothPermissions().toTypedArray())
    }

    private fun openAppSettings() {
        startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
        )
    }

    private fun requiredBluetoothPermissions(): List<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(
                android.Manifest.permission.BLUETOOTH_SCAN,
                android.Manifest.permission.BLUETOOTH_CONNECT,
                // android.Manifest.permission.BLUETOOTH_ADVERTISE // Only if app advertises
            )
        } else {
            // For Android < 12, location permission is required for BLE scanning
            listOf(android.Manifest.permission.ACCESS_FINE_LOCATION)
        }
}

@Composable
private fun BluetoothPermissionScreen(
    onAllow: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
        Surface(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier.safeDrawingPadding().padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("Bluetooth access needed", style = MaterialTheme.typography.headlineSmall)
                Text("The app uses Bluetooth to find your badge and send pictures to it.", textAlign = TextAlign.Center)
                Button(onClick = onAllow) { Text("Allow Bluetooth") }
                // Android stops showing its dialog after repeated refusals
                TextButton(onClick = onOpenSettings) { Text("Nothing happens? Open settings") }
            }
        }
    }
}

@Preview
@Composable
fun AppAndroidPreview() {
    App()
}
