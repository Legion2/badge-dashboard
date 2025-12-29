package io.github.legion2.badge_dashboard

interface Platform {
    val name: String
}

expect fun getPlatform(): Platform