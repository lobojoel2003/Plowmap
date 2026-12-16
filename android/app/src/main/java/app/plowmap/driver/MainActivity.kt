package app.plowmap.driver

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.plowmap.driver.ui.DriverViewModel
import app.plowmap.driver.ui.PlowmapRoot
import app.plowmap.driver.ui.theme.PlowmapTheme

class MainActivity : ComponentActivity() {

    private val viewModel: DriverViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        setContent {
            PlowmapTheme {
                val state by viewModel.state.collectAsStateWithLifecycle()
                PlowmapRoot(state = state, viewModel = viewModel)
            }
        }
    }
}
