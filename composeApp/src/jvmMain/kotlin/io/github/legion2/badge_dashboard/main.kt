package io.github.legion2.badge_dashboard

import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application

fun main() = application {
    Window(
        onCloseRequest = ::exitApplication,
        title = "Badge Dashboard",
    ) {
        App()
    }
}