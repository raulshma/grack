package com.raulshma.grack

import androidx.compose.ui.window.ComposeUIViewController

fun MainViewController(onDarkThemeChanged: (Boolean) -> Unit = {}) = ComposeUIViewController {
    App(onDarkThemeChanged = onDarkThemeChanged)
}
