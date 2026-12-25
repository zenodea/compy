package dev.compy.ui.workspace

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.automirrored.rounded.Label
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.compy.rex.ClientPrompt
import dev.compy.rex.PromptAnswer
import dev.compy.rex.PromptItem
import dev.compy.rex.PromptMode
import dev.compy.ui.common.EmptyState
import dev.compy.ui.common.LocalHaptics
import dev.compy.ui.common.Motion
import dev.compy.ui.common.RoundButton

/** The drawing for an icon a Rex action names on an item it offers. Null for none, or a name Compy doesn't know. */
internal fun promptIcon(name: String?): ImageVector? = when (name) {
    "document" -> Icons.AutoMirrored.Rounded.InsertDriveFile
    "folder" -> Icons.Rounded.Folder
    "branch" -> Icons.Rounded.AccountTree
    "terminal" -> Icons.Rounded.Terminal
    "code" -> Icons.Rounded.Code
    "server" -> Icons.Rounded.Dns
    "database" -> Icons.Rounded.Storage
    "package" -> Icons.Rounded.Inventory2
    "globe" -> Icons.Rounded.Public
    "link" -> Icons.Rounded.Link
    "person" -> Icons.Rounded.Person
    "tag" -> Icons.AutoMirrored.Rounded.Label
    "clock" -> Icons.Rounded.Schedule
    "star" -> Icons.Rounded.Star
    "gear" -> Icons.Rounded.Settings
    "plus" -> Icons.Rounded.Add
    else -> null
}

/**
 * A question from a Rex action on [host]: text to type, or a list to pick one or several from.
 * Typing narrows the list. Closing the sheet answers that it was cancelled, so the action that
 * asked stops waiting. [onAnswer] is called once.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PromptSheet(prompt: ClientPrompt, host: String, onAnswer: (PromptAnswer) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    // The cursor starts after the answer given ahead, so typing adds to it.
    var field by remember(prompt) { mutableStateOf(TextFieldValue(prompt.value, TextRange(prompt.value.length))) }
    val text = field.text
    val haptics = LocalHaptics.current
    var ticked by remember(prompt) { mutableStateOf(prompt.items.filter { it.selected }.map { it.id }.toSet()) }
    val picking = prompt.mode != PromptMode.Input
    val shown = if (picking) prompt.matching(text) else emptyList()
    val typed = text.trim()
    // What the keyboard's own button does: sends the text, or picks when only one thing is left.
    fun answer(with: PromptAnswer) {
        haptics.confirm()
        onAnswer(with)
    }
    fun go() {
        when (prompt.mode) {
            PromptMode.Input -> answer(PromptAnswer.Text(text))
            PromptMode.Multiple -> answer(PromptAnswer.Ids(prompt.items.map { it.id }.filter { it in ticked }))
            PromptMode.Single -> shown.singleOrNull()?.let { answer(PromptAnswer.Ids(listOf(it.id))) }
            PromptMode.Other -> shown.singleOrNull()?.let { answer(PromptAnswer.Ids(listOf(it.id))) }
                ?: if (typed.isNotEmpty()) answer(PromptAnswer.Text(typed)) else Unit
        }
    }
    ModalBottomSheet(
        onDismissRequest = { onAnswer(PromptAnswer.Cancelled) },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = scheme.surfaceContainer,
    ) {
        Column(Modifier.imePadding()) {
            Text(
                prompt.title,
                Modifier.padding(horizontal = 24.dp),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "Asked by $host",
                Modifier.padding(horizontal = 24.dp).padding(top = 2.dp, bottom = 12.dp),
                style = MaterialTheme.typography.labelMedium,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val focus = remember { FocusRequester() }
            // A question to type an answer to opens ready to type. A list opens whole, without
            // the keyboard over half of it.
            LaunchedEffect(prompt) { if (!picking) focus.requestFocus() }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .height(48.dp)
                    .clip(CircleShape)
                    .background(scheme.surfaceContainerHighest)
                    .padding(start = 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (picking) Icon(Icons.Rounded.Search, null, Modifier.padding(end = 12.dp).size(20.dp), tint = scheme.onSurfaceVariant)
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (text.isEmpty()) {
                        val hint = prompt.placeholder.ifEmpty { if (prompt.mode == PromptMode.Other) "Search, or type something else" else if (picking) "Search" else "" }
                        Text(hint, style = MaterialTheme.typography.bodyLarge, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    BasicTextField(
                        field, { field = it },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = scheme.onSurface),
                        cursorBrush = SolidColor(scheme.primary),
                        keyboardOptions = KeyboardOptions(imeAction = if (picking) ImeAction.Go else ImeAction.Done),
                        keyboardActions = KeyboardActions(onGo = { go() }, onDone = { go() }),
                        modifier = Modifier.fillMaxWidth().padding(end = 8.dp).focusRequester(focus),
                    )
                }
                AnimatedVisibility(
                    text.isNotEmpty(),
                    enter = fadeIn(Motion.enter(Motion.BRISK)) + scaleIn(Motion.enter(Motion.BRISK), initialScale = 0.8f),
                    exit = fadeOut(Motion.exit(Motion.QUICK)) + scaleOut(Motion.exit(Motion.QUICK), targetScale = 0.8f),
                ) {
                    RoundButton(Icons.Rounded.Close, "Clear", size = 40.dp, filled = false, tint = scheme.onSurfaceVariant) { field = TextFieldValue("") }
                }
            }
            if (picking) {
                // Gives way to the buttons below it, so the keyboard never pushes them out of reach.
                LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = 420.dp), contentPadding = PaddingValues(top = 6.dp, bottom = 8.dp)) {
                    items(shown, key = { it.id }) { item ->
                        PromptRow(
                            item,
                            checked = if (prompt.mode == PromptMode.Multiple) item.id in ticked else null,
                            modifier = Modifier.animateItem(fadeInSpec = Motion.enter(Motion.BRISK), placementSpec = Motion.spatialOffset(), fadeOutSpec = Motion.exit(Motion.QUICK)),
                        ) {
                            if (prompt.mode == PromptMode.Multiple) {
                                val on = item.id !in ticked
                                haptics.toggle(on)
                                ticked = if (on) ticked + item.id else ticked - item.id
                            } else {
                                answer(PromptAnswer.Ids(listOf(item.id)))
                            }
                        }
                    }
                    // Something that isn't on the list, when the action takes that.
                    if (prompt.mode == PromptMode.Other && typed.isNotEmpty()) {
                        item(key = "\u0000other") {
                            PromptRow(
                                PromptItem("", "Use “$typed”", icon = "plus"),
                                checked = null,
                                modifier = Modifier.animateItem(fadeInSpec = Motion.enter(Motion.BRISK), placementSpec = Motion.spatialOffset(), fadeOutSpec = Motion.exit(Motion.QUICK)),
                            ) {
                                answer(PromptAnswer.Text(typed))
                            }
                        }
                    }
                    if (shown.isEmpty() && !(prompt.mode == PromptMode.Other && typed.isNotEmpty())) {
                        item(key = "\u0000empty") {
                            if (prompt.items.isEmpty()) {
                                EmptyState(Icons.Rounded.Inbox, "Nothing to pick from", "The action offered no choices.", Modifier.fillMaxWidth().animateItem())
                            } else {
                                EmptyState(Icons.Rounded.SearchOff, "Nothing matches “$typed”", "Try fewer letters.", Modifier.fillMaxWidth().animateItem())
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (prompt.mode == PromptMode.Multiple) {
                    Text(
                        if (ticked.size == 1) "1 chosen" else "${ticked.size} chosen",
                        Modifier.padding(start = 8.dp),
                        style = MaterialTheme.typography.labelLarge,
                        color = scheme.onSurfaceVariant,
                    )
                }
                Box(Modifier.weight(1f))
                TextButton(onClick = { onAnswer(PromptAnswer.Cancelled) }) { Text("Cancel") }
                // A pick of one is answered by tapping it, so only the other kinds have a button to confirm.
                if (prompt.mode == PromptMode.Input || prompt.mode == PromptMode.Multiple) {
                    TextButton(onClick = ::go) { Text(prompt.confirm ?: "OK") }
                }
            }
        }
    }
}

/** One thing to pick: its icon, title, and what more the action says of it. [checked] is null where one tap picks. */
@Composable
private fun PromptRow(item: PromptItem, checked: Boolean?, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        promptIcon(item.icon)?.let { Icon(it, null, Modifier.padding(end = 16.dp).size(24.dp), tint = scheme.onSurfaceVariant) }
        Column(Modifier.weight(1f)) {
            Text(item.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (item.subtitle.isNotEmpty()) {
                Text(item.subtitle, style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (item.detail.isNotEmpty()) {
            Text(
                item.detail,
                Modifier.padding(start = 12.dp),
                style = MaterialTheme.typography.labelMedium,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        // Not a control of its own: the whole row is what's tapped.
        if (checked != null) Checkbox(checked, onCheckedChange = null, Modifier.padding(start = 12.dp))
    }
}
