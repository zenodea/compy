package dev.compy.ui.common

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.DeveloperBoard
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Laptop
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Work
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.compy.data.HostIcon

/** The drawing for each icon a host can have: the same Material symbols Renux draws. */
val HostIcon.image: ImageVector
    get() = when (this) {
        HostIcon.Laptop -> Icons.Rounded.Laptop
        HostIcon.Desktop -> Icons.Rounded.DesktopWindows
        HostIcon.Server -> Icons.Rounded.Dns
        HostIcon.Cloud -> Icons.Rounded.Cloud
        HostIcon.Storage -> Icons.Rounded.Storage
        HostIcon.Board -> Icons.Rounded.DeveloperBoard
        HostIcon.Router -> Icons.Rounded.Router
        HostIcon.Phone -> Icons.Rounded.Smartphone
        HostIcon.Home -> Icons.Rounded.Home
        HostIcon.Work -> Icons.Rounded.Work
        HostIcon.Game -> Icons.Rounded.SportsEsports
        HostIcon.Lab -> Icons.Rounded.Science
    }

/** A server's name and its icon, changed together. The icon is picked from two rows of six. */
@Composable
fun HostDialog(name: String, icon: HostIcon, onDismiss: () -> Unit, onConfirm: (String, HostIcon) -> Unit) {
    var text by remember { mutableStateOf(name) }
    var chosen by remember { mutableStateOf(icon) }
    val scheme = MaterialTheme.colorScheme
    val haptics = LocalHaptics.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Name and icon") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(text, { text = it }, singleLine = true, label = { Text("Name") }, modifier = Modifier.fillMaxWidth())
                // Says which icon is chosen in words, since a small drawing alone can be hard to tell.
                Text("Icon: ${chosen.label}", style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant)
                // Four to a row, so each is a fingertip wide on the narrowest phone.
                HostIcon.entries.chunked(4).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        row.forEach { option ->
                            val selected = option == chosen
                            val fill by animateColorAsState(if (selected) scheme.primaryContainer else scheme.surfaceContainerHighest, Motion.effects(), label = "icon-fill")
                            val ink by animateColorAsState(if (selected) scheme.onPrimaryContainer else scheme.onSurfaceVariant, Motion.effects(), label = "icon-ink")
                            Box(
                                Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .background(fill)
                                    .clickable(role = Role.RadioButton, onClickLabel = option.label) {
                                        if (!selected) haptics.tick()
                                        chosen = option
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(option.image, option.label, Modifier.size(24.dp), tint = ink)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    haptics.confirm()
                    onConfirm(text.trim(), chosen)
                },
                enabled = text.isNotBlank(),
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** A host's icon and name on one line, as the heading over what is on that host. */
@Composable
fun HostHeading(icon: String?, name: String, modifier: Modifier = Modifier) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(modifier.padding(end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(HostIcon.of(icon).image, null, Modifier.size(14.dp), tint = muted)
        Text(name, Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelMedium, color = muted, maxLines = 1)
    }
}
