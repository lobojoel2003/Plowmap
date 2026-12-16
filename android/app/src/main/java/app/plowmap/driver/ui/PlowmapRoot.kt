package app.plowmap.driver.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** Shows the sign-in screen or the route screen. */
@Composable
fun PlowmapRoot(state: DriverUiState, viewModel: DriverViewModel) {
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        if (state.signedIn) {
            RouteScreen(state = state.route, actions = viewModel)
        } else {
            LoginScreen(
                state = state.login,
                versionLabel = state.versionLabel,
                onServerUrlChange = viewModel::onServerUrlChange,
                onConnect = viewModel::loadTrucks,
                onTruckSelected = viewModel::onTruckSelected,
                onPinChange = viewModel::onPinChange,
                onSignIn = viewModel::signIn,
            )
        }
    }
}
