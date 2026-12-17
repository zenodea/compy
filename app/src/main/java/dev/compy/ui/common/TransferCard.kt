package dev.compy.ui.common

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.compy.AppState
import dev.compy.rex.files.FetchProgress
import dev.compy.rex.files.detail

/** How far along a transfer is, for its bar. */
internal sealed interface TransferBar {
    /** No bar: done, or failed. */
    data object None : TransferBar
    /** Moving, with no telling how far it has to go. */
    data object Unknown : TransferBar
    data class Part(val fraction: Float) : TransferBar
}

/**
 * One file or folder on its way to or from the host: an icon, what it is, how far along, and a
 * way to stop it. The one look for anything being transferred, uploads and downloads alike.
 * [floating] lifts it with a shadow, for a card that lies over other things.
 */
@Composable
internal fun TransferCard(
    icon: ImageVector,
    title: String,
    detail: String?,
    bar: TransferBar,
    modifier: Modifier = Modifier,
    failed: Boolean = false,
    iconTint: androidx.compose.ui.graphics.Color? = null,
    floating: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 3.dp)
            .then(if (floating) Modifier.shadow(6.dp, shape) else Modifier)
            .clip(shape)
            .background(if (failed) scheme.errorContainer else scheme.surfaceContainerHigh)
            .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val tint = if (failed) scheme.onErrorContainer else scheme.onSurfaceVariant
        Icon(icon, null, Modifier.size(18.dp), tint = iconTint ?: tint)
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodySmall,
                color = if (failed) scheme.onErrorContainer else scheme.onSurface,
                maxLines = if (failed) 3 else 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (detail != null) {
                Text(
                    detail,
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.MiddleEllipsis,
                )
            }
            when (bar) {
                TransferBar.None -> Unit
                TransferBar.Unknown -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp))
                is TransferBar.Part -> LinearProgressIndicator(
                    progress = { bar.fraction.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp),
                )
            }
        }
        actions()
    }
}

/**
 * The download under way, over whichever screen is up, just above the workspace's keys and tabs
 * like a message: what is coming, how far along, and a cross to stop it. A tap anywhere else goes
 * on as before, so the app can be used while it runs.
 */
@Composable
internal fun DownloadCard(app: AppState, modifier: Modifier = Modifier) {
    val download by app.download.collectAsStateWithLifecycle()
    // Kept while the card slides away, so it doesn't empty as it goes.
    var last by remember { mutableStateOf<FetchProgress?>(null) }
    download?.let { last = it }
    AnimatedVisibility(
        download != null,
        modifier,
        enter = slideInVertically(Motion.enter(Motion.MEDIUM)) { it / 2 } + fadeIn(Motion.enter(Motion.BRISK)),
        exit = slideOutVertically(Motion.exit(Motion.BRISK)) { it / 2 } + fadeOut(Motion.exit(Motion.SHORT)),
    ) {
        val progress = last ?: return@AnimatedVisibility
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            TransferCard(
                Icons.Rounded.Download,
                "Downloading ${progress.name}",
                progress.detail(),
                downloadBar(progress),
                Modifier.widthIn(max = 560.dp),
                floating = true,
            ) {
                RoundButton(Icons.Rounded.Close, "Stop download", size = 32.dp, filled = false, tint = MaterialTheme.colorScheme.onSurfaceVariant) {
                    app.cancelDownload()
                }
            }
        }
    }
}

/** A file's bar fills as it arrives. A folder's size isn't known ahead, so its bar only moves. */
internal fun downloadBar(progress: FetchProgress): TransferBar =
    if (!progress.folder && progress.total > 0) TransferBar.Part(progress.bytes.toFloat() / progress.total) else TransferBar.Unknown
