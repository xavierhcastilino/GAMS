package edu.git.gams

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import edu.git.gams.data.api.ApiClient
import edu.git.gams.data.storage.SessionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import edu.git.gams.ui.screens.LoginScreen
import edu.git.gams.ui.screens.StudentScreen
import edu.git.gams.ui.screens.TeacherScreen
import edu.git.gams.ui.theme.GAMSTheme

class MainActivity : ComponentActivity() {

    private lateinit var sessionManager: SessionManager

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        // Permissions handled
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        sessionManager = SessionManager(this)

        // Pre-warm TLS connection & Render instance immediately on launch
        lifecycleScope.launch(Dispatchers.IO) {
            ApiClient.warmUpServices()
        }

        // Request runtime permissions for Camera and Microphone
        checkAndRequestPermissions()

        setContent {
            GAMSTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    var currentRole by remember { mutableStateOf(sessionManager.getRole()) }
                    var isLoggedIn by remember { mutableStateOf(sessionManager.isLoggedIn()) }

                    LaunchedEffect(Unit) {
                        withContext(Dispatchers.IO) {
                            ApiClient.warmUpServices()
                        }
                    }

                    if (!isLoggedIn || (currentRole != "teacher" && currentRole != "student")) {
                        if (isLoggedIn) sessionManager.clear()
                        LoginScreen(
                            sessionManager = sessionManager,
                            onLoginSuccess = { user ->
                                currentRole = user.role
                                isLoggedIn = true
                            }
                        )
                    } else if (currentRole == "teacher") {
                        TeacherScreen(
                            sessionManager = sessionManager,
                            onLogout = {
                                isLoggedIn = false
                                currentRole = null
                            }
                        )
                    } else {
                        StudentScreen(
                            sessionManager = sessionManager,
                            onLogout = {
                                isLoggedIn = false
                                currentRole = null
                            }
                        )
                    }
                }
            }
        }
    }


    override fun onResume() {
        super.onResume()
        lifecycleScope.launch(Dispatchers.IO) {
            ApiClient.warmUpServices()
        }
    }

    private fun checkAndRequestPermissions() {
        val permissionsToRequest = mutableListOf<String>()

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            permissionsToRequest.add(Manifest.permission.CAMERA)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            permissionsToRequest.add(Manifest.permission.RECORD_AUDIO)
        }

        if (permissionsToRequest.isNotEmpty()) {
            permissionLauncher.launch(permissionsToRequest.toTypedArray())
        }

    }
}