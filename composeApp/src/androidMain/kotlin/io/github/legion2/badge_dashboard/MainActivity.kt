package io.github.legion2.badge_dashboard

import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import androidx.core.content.ContextCompat
import org.koin.compose.KoinContext

class MainActivity : ComponentActivity() {
    private val requestPermissionsLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { _ ->
            // No-op: UI/logic in common code should handle missing permissions gracefully.
        }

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
        requestBluetoothPermissionsIfNeeded()
        setContent {
            KoinContext((application as MainApplication).koin.koin) {
                App()
            }
        }
    }

    private fun requestBluetoothPermissionsIfNeeded() {
        val needed =
            requiredBluetoothPermissions().filterNot { perm ->
                ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED
            }
        if (needed.isNotEmpty()) {
            requestPermissionsLauncher.launch(needed.toTypedArray())
        }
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

@Preview
@Composable
fun AppAndroidPreview() {
    App()
}
