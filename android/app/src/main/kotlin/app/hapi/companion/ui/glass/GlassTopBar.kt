package app.hapi.companion.ui.glass

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable

/**
 * Transparent top bars: the aurora canvas is the chrome. Titles and icons take
 * the scheme's on-surface inks; scrolling content never sits under an opaque
 * strip, so the glass language starts at the very top of the screen.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun glassTopAppBarColors(): TopAppBarColors = TopAppBarDefaults.topAppBarColors(
    containerColor = androidx.compose.ui.graphics.Color.Transparent,
    scrolledContainerColor = androidx.compose.ui.graphics.Color.Transparent,
    navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
    titleContentColor = MaterialTheme.colorScheme.onSurface,
    actionIconContentColor = MaterialTheme.colorScheme.onSurface,
)
