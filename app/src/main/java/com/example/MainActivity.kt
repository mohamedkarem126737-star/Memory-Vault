package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.auth.attemptAutoSignIn
import com.example.auth.signOutFromGoogle
import com.example.data.local.GuestVaultDatabase
import com.example.data.repository.GuestRepository
import com.example.data.repository.VaultRepository
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.OwnerConsoleScreen
import com.example.ui.screens.VaultHomeScreen
import com.example.ui.theme.MemoryVaultTheme
import com.example.ui.viewmodel.VaultViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

internal fun FirebaseAuth.authStateFlow(): Flow<FirebaseUser?> = callbackFlow {
    val listener = FirebaseAuth.AuthStateListener { auth ->
        trySend(auth.currentUser)
    }
    addAuthStateListener(listener)
    awaitClose { removeAuthStateListener(listener) }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MemoryVaultTheme {
                AppContent()
            }
        }
    }
}

@Composable
private fun AppContent(auth: FirebaseAuth = Firebase.auth) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val currentUser by auth.authStateFlow().collectAsStateWithLifecycle(initialValue = auth.currentUser)
    var isGuestMode by remember { mutableStateOf(false) }
    var showOwnerConsole by remember { mutableStateOf(false) }

    // Silent auto sign-in on cold start if Google credentials are already authorized
    LaunchedEffect(Unit) {
        if (auth.currentUser == null) {
            attemptAutoSignIn(
                context = context,
                credentialManager = credentialManager,
                onAuthSuccess = { isGuestMode = false },
                onUnauthenticated = {},
                scope = scope,
            )
        }
    }

    // Reset sub-screen state when user signs out
    DisposableEffect(currentUser) {
        if (currentUser == null) {
            showOwnerConsole = false
        }
        onDispose {}
    }

    val user = currentUser
    if (user == null && !isGuestMode) {
        AuthScreen(
            onAuthSuccess = { isGuestMode = false },
            onContinueAsGuest = { isGuestMode = true },
        )
    } else if (user == null && isGuestMode) {
        key("guest_session") {
            val viewModel: VaultViewModel = viewModel(
                key = "guest_session",
                factory = viewModelFactory {
                    initializer {
                        val app = checkNotNull(this[APPLICATION_KEY])
                        val guestDb = GuestVaultDatabase.getInstance(app)
                        VaultViewModel(
                            vaultRepository = null,
                            guestRepository = GuestRepository(guestDb.guestMemoryDao()),
                            currentUserId = null,
                            currentUserEmail = null,
                            isEmailVerified = false,
                            isGuestMode = true,
                            firebaseUser = null,
                        )
                    }
                },
            )
            VaultHomeScreen(
                viewModel = viewModel,
                userDisplayName = "Guest",
                userEmail = null,
                onOpenOwnerConsole = {},
                onSignOutOrSwitchAccount = { isGuestMode = false },
            )
        }
    } else if (user != null) {
        val uid = user.uid
        key(uid) {
            val viewModel: VaultViewModel = viewModel(
                key = uid,
                factory = viewModelFactory {
                    initializer {
                        val app = checkNotNull(this[APPLICATION_KEY])
                        val databaseId = app.getString(R.string.firestore_database_id)
                        val db = FirebaseFirestore.getInstance(databaseId)
                        val guestDb = GuestVaultDatabase.getInstance(app)
                        VaultViewModel(
                            vaultRepository = VaultRepository(db, Firebase.auth),
                            guestRepository = GuestRepository(guestDb.guestMemoryDao()),
                            currentUserId = uid,
                            currentUserEmail = user.email,
                            isEmailVerified = user.isEmailVerified,
                            isGuestMode = false,
                            firebaseUser = user,
                        )
                    }
                },
            )

            if (showOwnerConsole) {
                OwnerConsoleScreen(
                    viewModel = viewModel,
                    onBack = { showOwnerConsole = false },
                )
            } else {
                VaultHomeScreen(
                    viewModel = viewModel,
                    userDisplayName = user.displayName?.takeIf { it.isNotBlank() }
                        ?: user.email?.substringBefore("@")
                        ?: "User",
                    userEmail = user.email,
                    onOpenOwnerConsole = { showOwnerConsole = true },
                    onSignOutOrSwitchAccount = {
                        showOwnerConsole = false
                        signOutFromGoogle(
                            credentialManager = credentialManager,
                            scope = scope,
                        )
                    },
                )
            }
        }
    }
}
