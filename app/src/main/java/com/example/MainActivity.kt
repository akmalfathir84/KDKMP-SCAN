package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.AdminLockManager
import com.example.core.AdminLockStatus
import com.example.core.configureAppCheck
import com.example.ui.MainAppScaffold
import com.example.ui.screens.AdminLoginScreen
import com.example.ui.theme.PindaiKtpTheme
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure Firebase App Check with launch intent before UI or ViewModels.
        configureAppCheck(this, intent)

        // STEP 2: Enable edge-to-edge display and render Compose UI.
        enableEdgeToEdge()
        setContent {
            PindaiKtpTheme {
                PindaiKtpRoot()
            }
        }
    }
}

@Composable
private fun PindaiKtpRoot() {
    val context = LocalContext.current
    val adminLockManager = remember(context) { AdminLockManager(context.applicationContext) }
    val lockStatus by adminLockManager.lockStatusFlow.collectAsStateWithLifecycle(
        initialValue = AdminLockStatus()
    )

    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }
    var isAdminLoggedIn by rememberSaveable { mutableStateOf(false) }

    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }

    if (!isAdminLoggedIn) {
        AdminLoginScreen(
            lockStatus = lockStatus,
            onCreateCredentials = { u, p -> adminLockManager.saveCredentials(u, p) },
            onVerifyCredentials = { u, p -> adminLockManager.verifyCredentials(u, p) },
            onLoginSuccess = { isAdminLoggedIn = true }
        )
    } else {
        // Key by Google UID (or "local_admin" when unlinked) so linking/switching accounts
        // cleanly recreates ViewModels and Firestore listeners.
        val scopeKey = currentUser?.uid ?: "local_admin"
        key(scopeKey) {
            MainAppScaffold(
                currentUserId = currentUser?.uid,
                googleEmail = currentUser?.email.orEmpty(),
                googleDisplayName = currentUser?.displayName.orEmpty(),
                adminLockManager = adminLockManager,
                lockStatus = lockStatus,
                onGoogleLinkedSuccess = { currentUser = Firebase.auth.currentUser },
                onLockAdminDashboard = { isAdminLoggedIn = false }
            )
        }
    }
}
