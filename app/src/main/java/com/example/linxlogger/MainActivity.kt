package com.example.linxlogger

import android.Manifest
import android.os.Build
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import com.example.linxlogger.ui.MainScreen
import com.example.linxlogger.ui.theme.LinxLoggerTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    /** Set when the request came from the Connect button (vs. the automatic one on launch). */
    private var connectAfterPermissions = false

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        // Only Bluetooth is required; notifications are optional (no ongoing notification without them).
        if (hasBluetoothPermissions()) {
            if (connectAfterPermissions) viewModel.connect() else viewModel.autoStartOnce()
        } else {
            viewModel.onPermissionsDenied()
        }
        connectAfterPermissions = false
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Connect automatically on launch if we already have permission;
        // otherwise ask once (the result callback connects).
        if (hasBluetoothPermissions()) viewModel.autoStartOnce()
        val missing = missingPermissions()
        if (missing.isNotEmpty() && savedInstanceState == null) permissionLauncher.launch(missing)

        setContent {
            LinxLoggerTheme {
                MainScreen(
                    viewModel = viewModel,
                    onConnectClick = { requestPermissionsAndConnect() },
                    onDisconnectClick = { viewModel.disconnect() }
                )
            }
        }
    }

    private fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private fun hasBluetoothPermissions() = bluetoothPermissions().all(::granted)

    /** Bluetooth (required) + notifications (optional, Android 13+) not granted yet. */
    private fun missingPermissions(): Array<String> {
        val wanted = bluetoothPermissions().toMutableList()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) wanted += Manifest.permission.POST_NOTIFICATIONS
        return wanted.filterNot(::granted).toTypedArray()
    }

    private fun requestPermissionsAndConnect() {
        if (hasBluetoothPermissions()) return viewModel.connect()
        connectAfterPermissions = true
        permissionLauncher.launch(missingPermissions())
    }

    private fun bluetoothPermissions(): Array<String> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT
            )
        } else {
            arrayOf(
                Manifest.permission.BLUETOOTH,
                Manifest.permission.ACCESS_FINE_LOCATION
            )
        }
    }
}