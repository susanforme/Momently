package app.momently

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.momently.data.openMediaLibrary
import app.momently.data.servers.platformVault

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val files = AndroidBackupFiles(this)
        val vault = platformVault(applicationContext)
        val schedule: (Boolean) -> Unit = { enabled -> scheduleServerWork(applicationContext, enabled) }
        setContent {
            LibraryHost(
                files = files,
                serverPermissions = { ServerPermissions() },
                vault = vault,
                schedule = schedule,
            ) {
                openMediaLibrary(applicationContext)
            }
        }
    }
}
