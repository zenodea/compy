package dev.compy.ui.files

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.compy.ui.chat.CopyButton
import dev.compy.ui.chat.MdBlock
import dev.compy.ui.chat.inlineMarkdown
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A bounded, scrollable reading surface shared by Markdown panes and remote file previews. */
@Composable
internal fun MarkdownDocument(
    source: String,
    modifier: Modifier = Modifier,
    heading: String? = null,
    navigationRevision: String? = null,
    onOpenPath: ((String) -> Unit)? = null,
) {
    // Keep showing the last complete frame while a live document changes.
    val result by produceState<MarkdownLayout?>(null, source) {
        value = withContext(Dispatchers.Default) { MarkdownLayout(source) }
    }
    val page = result
    val scheme = MaterialTheme.colorScheme
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var jumped by rememberSaveable(heading, navigationRevision) { mutableStateOf(false) }
    LaunchedEffect(heading, navigationRevision, page) {
        if (heading != null && !jumped && page?.source == source) {
            val target = page.headingIndex(heading) ?: return@LaunchedEffect
            list.scrollToItem(target)
            jumped = true
        }
    }
    fun localLink(url: String): (() -> Unit)? {
        val path = documentDestination(url) ?: return null
        if (path.startsWith('#')) {
            val target = page?.headingIndex(path) ?: return null
            return { scope.launch { list.animateScrollToItem(target) } }
        }
        if (onOpenPath == null) return null
        return { onOpenPath(path) }
    }
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        when {
            page == null -> CircularProgressIndicator(Modifier.align(Alignment.Center).size(24.dp), strokeWidth = 2.dp)
            page.blocks.isEmpty() -> Text("This document is empty", Modifier.align(Alignment.Center), color = scheme.onSurfaceVariant)
            else -> SelectionContainer {
                LazyColumn(
                    Modifier.widthIn(max = 720.dp).fillMaxSize(),
                    state = list,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
                ) {
                    items(page.blocks.size, key = { page.keys[it] }) { index ->
                        val block = page.blocks[index]
                        val space = when {
                            index == 0 -> 0.dp
                            block is MdBlock.Heading -> 20.dp
                            block is MdBlock.Item && page.blocks[index - 1] is MdBlock.Item -> 4.dp
                            else -> 10.dp
                        }
                        Box(Modifier.fillMaxWidth().padding(top = space)) {
                            DocumentBlock(block) { text ->
                                inlineMarkdown(text, scheme.surfaceContainerHighest, scheme.primary, ::localLink)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DocumentBlock(block: MdBlock, inline: (String) -> AnnotatedString) {
    val type = MaterialTheme.typography
    val scheme = MaterialTheme.colorScheme
    when (block) {
        is MdBlock.Heading -> Text(
            inline(block.text),
            Modifier.semantics { heading() },
            style = when (block.level) {
                1 -> type.headlineSmall
                2 -> type.titleLarge
                3 -> type.titleMedium
                else -> type.titleSmall
            },
            fontWeight = FontWeight.SemiBold,
            color = scheme.onSurface,
        )
        is MdBlock.Paragraph -> Text(inline(block.text), style = type.bodyLarge, color = scheme.onSurface)
        is MdBlock.Item -> Row(Modifier.padding(start = (block.depth * 12).dp)) {
            val checked = block.checked
            DisableSelection {
                if (checked == null) {
                    Text(block.marker, Modifier.widthIn(min = 20.dp).padding(end = 6.dp), style = type.bodyLarge, color = scheme.onSurfaceVariant)
                } else {
                    Icon(
                        if (checked) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank,
                        if (checked) "Completed" else "Not completed",
                        Modifier.padding(top = 3.dp, end = 8.dp).size(18.dp),
                        tint = if (checked) scheme.primary else scheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                inline(block.text),
                style = type.bodyLarge,
                color = if (checked == true) scheme.onSurfaceVariant else scheme.onSurface,
                textDecoration = if (checked == true) TextDecoration.LineThrough else null,
            )
        }
        is MdBlock.Quote -> Text(
            inline(block.text),
            Modifier.drawBehind { drawRect(scheme.primary, size = Size(3.dp.toPx(), size.height)) }
                .padding(start = 14.dp, top = 4.dp, bottom = 4.dp),
            style = type.bodyLarge,
            color = scheme.onSurfaceVariant,
        )
        is MdBlock.Code -> CodeBlock(block)
        is MdBlock.Table -> Table(block, inline)
        MdBlock.Rule -> HorizontalDivider(Modifier.padding(vertical = 6.dp))
    }
}

@Composable
private fun CodeBlock(code: MdBlock.Code) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(scheme.surfaceContainerHigh)) {
        DisableSelection {
            Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    code.language.ifEmpty { "Code" }, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
                    color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                CopyButton(code.text, Modifier.size(48.dp))
            }
        }
        Text(
            code.text,
            Modifier.horizontalScroll(rememberScrollState()).widthIn(max = 4096.dp).padding(start = 12.dp, end = 12.dp, bottom = 14.dp),
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = FontFamily.Monospace,
            color = scheme.onSurface,
        )
    }
}

@Composable
private fun Table(table: MdBlock.Table, inline: (String) -> AnnotatedString) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    BoxWithConstraints(Modifier.fillMaxWidth().clip(shape).border(1.dp, scheme.outlineVariant, shape)) {
        // Make short columns compact and let prose wrap. A wide table pans as a single unit.
        val widths = remember(table, maxWidth) {
            val columns = table.rows.maxOf { it.size }
            val natural = List(columns) { i -> (24 + table.rows.maxOf { it.getOrNull(i)?.length ?: 0 }.coerceIn(5, 26) * 8).dp }
            val extra = (maxWidth - natural.reduce { a, b -> a + b }).coerceAtLeast(0.dp) / columns
            natural.map { it + extra }
        }
        val totalWidth = widths.reduce { a, b -> a + b }
        Column(Modifier.horizontalScroll(rememberScrollState())) {
            table.rows.forEachIndexed { index, cells ->
                if (index != 0) HorizontalDivider(Modifier.width(totalWidth))
                Row(if (index == 0) Modifier.background(scheme.surfaceContainerHigh) else Modifier) {
                    widths.forEachIndexed { column, width ->
                        Text(
                            inline(cells.getOrNull(column).orEmpty()),
                            Modifier.width(width).padding(horizontal = 12.dp, vertical = 8.dp),
                            textAlign = table.alignment.getOrNull(column),
                            style = if (index == 0) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium,
                            color = scheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}
