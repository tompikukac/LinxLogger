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

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val allGranted = permissions.values.all { it }
        if (allGranted) viewModel.connect() else viewModel.onPermissionsDenied()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Connect automatically on launch if we already have permission;
        // otherwise ask once (the result callback connects).
        if (hasPermissions()) viewModel.autoStartOnce()
        else if (savedInstanceState == null) permissionLauncher.launch(requiredPermissions())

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

    private fun hasPermissions() = requiredPermissions().all {
        checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
    }

    private fun requestPermissionsAndConnect() = permissionLauncher.launch(requiredPermissions())

    private fun requiredPermissions(): Array<String> {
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