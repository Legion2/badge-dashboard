package io.github.legion2.badge_dashboard.dashboard

import io.github.legion2.badge_dashboard.data.FullScreenBitMap
import kotlinx.coroutines.flow.Flow

/**
 * Interface representing a dashboard that can display content on the badge screen.
 */
interface Dashboard {
    /**
     * Unique identifier for this dashboard
     */
    val name: String

    /**
     * User-friendly display name for this dashboard
     */
    val displayName: String

    /**
     * Flow of bitmap data to display on the screen
     */
    val content: Flow<FullScreenBitMap>
}
