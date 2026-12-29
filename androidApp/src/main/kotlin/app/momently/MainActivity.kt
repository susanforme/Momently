package app.momently

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.momently.data.openMediaLibrary

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val files = AndroidBackupFiles(this)
        setContent {
            LibraryHost(files = files, serverPermissions = { ServerPermissions() }) {
                openMediaLibrary(applicationContext)
            }
        }
    }
}
