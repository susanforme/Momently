package app.momently

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

/** Public HTTPS servers remain usable regardless of the local network grant. */
@Composable
internal fun ComponentActivity.ServerPermissions() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN) return
    val permission = Manifest.permission.ACCESS_LOCAL_NETWORK
    fun isGranted() = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    var granted by remember(this) { mutableStateOf(isGranted()) }
    var settingsFailed by remember { mutableStateOf(false) }
    var denied by rememberSaveable { mutableStateOf(false) }
    DisposableEffect(this) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                granted = isGranted()
                if (granted) {
                    denied = false
                    settingsFailed = false
                }
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    if (granted) return

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it
        denied = !it
    }
    val settingsOnly = denied && !shouldShowRequestPermissionRationale(permission)
    Column {
        Text(
            stringResource(if (settingsOnly) R.string.network_permission_settings else R.string.network_permission_info),
            style = MaterialTheme.typography.bodyMedium,
        )
        if (settingsOnly) {
            OutlinedButton(onClick = {
                settingsFailed = try {
                    startActivity(appPermissionsIntent(packageName))
                    false
                } catch (_: ActivityNotFoundException) {
                    true
                } catch (_: SecurityException) {
                    true
                }
            }) {
                Text(stringResource(R.string.network_permission_open_settings))
            }
            if (settingsFailed) {
                Text(stringResource(R.string.network_permission_settings_failed), color = MaterialTheme.colorScheme.error)
            }
        } else {
            OutlinedButton(onClick = { launcher.launch(permission) }) {
                Text(stringResource(R.string.network_permission_request))
            }
        }
    }
}

internal fun appPermissionsIntent(packageName: String): Intent =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
