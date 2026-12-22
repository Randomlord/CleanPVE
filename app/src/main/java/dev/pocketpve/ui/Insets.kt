package dev.pocketpve.ui

import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.ui.Modifier

/**
 * Pads for status bars, navigation bars, display cutouts, and the IME.
 * Use on destinations that sit outside [MainShell]'s Scaffold, which already
 * applies and consumes those insets for the tab screens.
 */
fun Modifier.fullScreenSafeInsets(): Modifier = safeDrawingPadding()
