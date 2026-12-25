package dev.compy.ui.chat

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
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
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.compy.ui.common.Motion
import dev.compy.ui.common.RoundButton

@Composable
internal fun ReplyPreview(quote: String, modifier: Modifier = Modifier, onCancel: () -> Unit) {
    QuoteRow(quote, modifier.fillMaxWidth(), onCancel = onCancel)
}

@Composable
internal fun SentReplyText(text: String, highlight: String) {
    val reply = remember(text) { sentReply(text) }
    if (reply != null) QuoteRow(reply.quote, highlight = highlight)
    val body = reply?.body ?: text
    if (body.isNotEmpty()) Text(
        highlightMatch(AnnotatedString(body), highlight),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onPrimaryContainer,
    )
}

@Composable
private fun QuoteRow(quote: String, modifier: Modifier = Modifier, highlight: String = "", onCancel: (() -> Unit)? = null) {
    val scheme = MaterialTheme.colorScheme
    var expanded by remember(quote) { mutableStateOf(false) }
    val toggle = if (onCancel == null) Modifier.clickable(onClickLabel = if (expanded) "Collapse quote" else "Expand quote") {
        expanded = !expanded
    } else Modifier
    Row(
        modifier.clip(RoundedCornerShape(10.dp)).background(scheme.primary.copy(alpha = 0.09f))
            .then(toggle).animateContentSize(Motion.move(Motion.BRISK), alignment = Alignment.TopStart).height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(Modifier.width(3.dp).fillMaxHeight().background(scheme.primary))
        Column(Modifier.weight(1f, fill = onCancel != null).padding(vertical = 7.dp, horizontal = 4.dp)) {
            if (onCancel != null) Text("Replying to", style = MaterialTheme.typography.labelMedium, color = scheme.primary)
            Text(
                highlightMatch(AnnotatedString(quote), highlight),
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurface,
                maxLines = if (expanded || (highlight.isNotBlank() && quote.contains(highlight, ignoreCase = true))) Int.MAX_VALUE else 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (onCancel != null) RoundButton(Icons.Rounded.Close, "Cancel reply", filled = false, onClick = onCancel)
    }
}
