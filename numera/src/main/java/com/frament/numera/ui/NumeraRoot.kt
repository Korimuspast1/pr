package com.frament.numera.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.frament.numera.ui.auth.AuthViewModel
import com.frament.numera.ui.auth.Session
import com.frament.numera.ui.components.NumeraLogo
import com.frament.numera.ui.navigation.AuthNavHost
import com.frament.numera.ui.navigation.MainNavHost
import com.frament.numera.ui.theme.Gold

/**
 * Root composable. Picks the navigation graph from the auth session:
 * loading → splash, signed out → login/register, signed in → main tabs.
 */
@Composable
fun NumeraRoot() {
    val authViewModel: AuthViewModel = viewModel()
    val session by authViewModel.session.collectAsStateWithLifecycle()

    when (val current = session) {
        Session.Loading -> SplashScreen()
        Session.SignedOut -> AuthNavHost(authViewModel = authViewModel)
        is Session.SignedIn -> MainNavHost(authViewModel = authViewModel, user = current.user)
    }
}

@Composable
private fun SplashScreen() {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            NumeraLogo(size = 72.dp)
            Text("Numera", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onBackground)
            Spacer(Modifier.height(4.dp))
            CircularProgressIndicator(color = Gold, strokeWidth = 3.dp)
        }
    }
}
