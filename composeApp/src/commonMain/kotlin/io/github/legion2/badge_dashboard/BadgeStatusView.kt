package io.github.legion2.badge_dashboard

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BluetoothDisabled
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.SettingsInputAntenna
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.legion2.badge_dashboard.data.BadgeShows
import io.github.legion2.badge_dashboard.data.StreamManager
import io.github.legion2.badge_dashboard.data.detail
import io.github.legion2.badge_dashboard.data.title

/** How a state looks: its own icon and its own colours, next to its words. */
private class Look(
    val icon: ImageVector,
    val container: Color,
    val content: Color,
    val outlined: Boolean,
)

@Composable
private fun BadgeShows.look(): Look {
    val colors = MaterialTheme.colorScheme
    return when (this) {
        // Filled: something of the user's is on the display. Outlined: it is not, or nobody knows.
        is BadgeShows.Running -> Look(Icons.Default.Memory, colors.primaryContainer, colors.onPrimaryContainer, outlined = false)
        is BadgeShows.Streaming -> Look(Icons.Default.SettingsInputAntenna, colors.tertiaryContainer, colors.onTertiaryContainer, outlined = false)
        is BadgeShows.NotRunning -> Look(Icons.Default.ErrorOutline, colors.errorContainer, colors.onErrorContainer, outlined = false)
        BadgeShows.NoBadgeChosen, BadgeShows.NotConnected -> Look(Icons.Default.BluetoothDisabled, colors.surface, colors.onSurfaceVariant, outlined = true)
        BadgeShows.NoProgram, is BadgeShows.CannotTell -> Look(Icons.Default.HelpOutline, colors.surface, colors.onSurface, outlined = true)
    }
}

/**
 * Says what the badge shows right now: its own program, frames from this app, or nothing that can be known.
 *
 * @param extra more to say below, such as how the open program relates to the one on the badge
 */
@Composable
internal fun BadgeStatus(
    shows: BadgeShows,
    modifier: Modifier = Modifier,
    extra: String? = null,
    action: (@Composable () -> Unit)? = null,
) {
    val look = shows.look()
    Surface(
        color = look.container,
        contentColor = look.content,
        shape = MaterialTheme.shapes.medium,
        border = if (look.outlined) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null,
        modifier = modifier.fillMaxWidth().semantics { contentDescription = "Badge: ${shows.title()}" },
    ) {
        Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Icon(look.icon, contentDescription = null, modifier = Modifier.padding(top = 2.dp).size(22.dp))
            Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
                Text(shows.title(), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(shows.detail(), style = MaterialTheme.typography.bodySmall)
                extra?.let { Text(it, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 4.dp)) }
                action?.invoke()
            }
        }
    }
}

/** The state of the badge with the way back to streaming, for the screens that do not deal with one program. */
@Composable
internal fun BadgeStatusCard(
    streamManager: StreamManager,
    modifier: Modifier = Modifier,
) {
    val shows by streamManager.shows.collectAsState(BadgeShows.NoBadgeChosen)
    val paused by streamManager.paused.collectAsState()
    BadgeStatus(
        shows,
        modifier,
        extra = "Dashboards are not sent to the badge, so that it keeps showing its own program.".takeIf { paused },
        action =
            if (paused) {
                { TextButton(onClick = { streamManager.paused.value = false }) { Text("Stream dashboards again") } }
            } else {
                null
            },
    )
}

/** The line under a preview: what is seen there is simulated in the app and is not what the badge shows. */
@Composable
internal fun PreviewOnlyLabel(
    text: String,
    modifier: Modifier = Modifier,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier) {
        Icon(Icons.Default.Visibility, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 6.dp))
    }
}
