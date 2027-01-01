@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.bookdock.android.ui

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp

// Keep the underlying screens stable while the immersive reader animates the bars.
@Composable
fun stableStatusTopPadding(): Dp =
    WindowInsets.statusBarsIgnoringVisibility.asPaddingValues().calculateTopPadding()
