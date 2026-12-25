package dev.compy.ui.settings

import android.content.Context
import android.graphics.Paint
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.compy.AppState
import dev.compy.rex.stream.TerminalColors
import dev.compy.term.Contrast
import dev.compy.term.ImportedTheme
import dev.compy.term.TerminalFonts
import dev.compy.term.ThemeImport
import dev.compy.term.Themes
import dev.compy.term.Themes.toTheme
import dev.compy.term.followingSystem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.min
import dev.compy.ui.common.CompyDropdownMenu
import dev.compy.ui.common.MOTION_SHORT
import dev.compy.ui.common.TerminalThemes
import dev.compy.ui.common.motion
import dev.compy.ui.common.wallpaperScheme

/** Opens the theme picker from anywhere: settings, or the command menu. */
object ThemePicker {
    val open = MutableStateFlow(false)

    fun show() {
        open.value = true
    }
}

/** Shows the theme picker over whatever is on screen while it's open, so panes behind it change as themes are picked. */
@Composable
fun ThemePickerHost(app: AppState) {
    val open by ThemePicker.open.collectAsStateWithLifecycle()
    if (open) ThemePickerSheet(app, onDismiss = { ThemePicker.open.value = false })
}

private class Choice(val id: String, val name: String, val colors: TerminalColors, val imported: ImportedTheme? = null)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ThemePickerSheet(app: AppState, onDismiss: () -> Unit) {
    val settings by app.settings.collectAsStateWithLifecycle()
    val systemDark by app.systemDark.collectAsStateWithLifecycle()
    val fonts by app.fonts.collectAsStateWithLifecycle()
    val connections by app.connections.collectAsStateWithLifecycle()
    val selection by app.selection.collectAsStateWithLifecycle()
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    // Which of the two is being chosen when there's one for each mode. It starts on the one on screen.
    var editingLight by remember { mutableStateOf(!systemDark) }
    val lightSlot = settings.terminalThemeFollowsSystem && editingLight
    val chosen = if (lightSlot) settings.terminalThemeLight else settings.terminalTheme
    var message by remember { mutableStateOf<String?>(null) }
    var messageIsError by remember { mutableStateOf(false) }
    var importMenu by remember { mutableStateOf(false) }
    var pasting by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<ImportedTheme?>(null) }

    fun choose(id: String) {
        message = null
        app.updateSettings { if (lightSlot) it.copy(terminalThemeLight = id) else it.copy(terminalTheme = id) }
    }

    fun addImported(theme: ImportedTheme) {
        val toLight = lightSlot
        app.updateSettings { s ->
            val kept = (s.importedThemes + theme).takeLast(Themes.MAX_IMPORTED)
            if (toLight) s.copy(importedThemes = kept, terminalThemeLight = theme.id) else s.copy(importedThemes = kept, terminalTheme = theme.id)
        }
        message = "Imported ${theme.name}"
        messageIsError = false
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        // Off the main thread: a file kept in the cloud is downloaded as it's read.
        app.scope.launch(Dispatchers.IO) {
            val result = readThemeFile(context, uri)
            withContext(Dispatchers.Main) {
                when (result) {
                    is ThemeImport.Result.Ok -> addImported(result.theme)
                    is ThemeImport.Result.Failed -> {
                        message = result.message
                        messageIsError = true
                    }
                }
            }
        }
    }

    val hostColors = remember(connections, selection, settings.hostThemes) {
        val serverId = selection?.serverId ?: connections.keys.firstOrNull()
        connections[serverId]?.hostTheme?.value
            ?: settings.hostThemes[serverId]?.let { Themes.colors(it.foreground, it.background, it.cursor, 0, 0, 0, it.ansi.withIndex().associate { (i, v) -> i to v }, it.scheme != "light") }
    }
    val wantDark = !lightSlot
    val choices = buildList {
        add(Choice(Themes.HOST, Themes.name(Themes.HOST, emptyList()), hostColors ?: Themes.ENGINE_DEFAULT))
        // As the app's own wallpaper colors will be once it's chosen, not as they are now.
        val wallpaperDark = if (settings.terminalThemeFollowsSystem) !editingLight else when (settings.themeMode) {
            "light" -> false
            "dark" -> true
            else -> systemDark
        }
        val wallpaper = remember(wallpaperDark, settings.dynamicColor, settings.amoled) {
            wallpaperScheme(context, wallpaperDark, settings.dynamicColor, settings.amoled)
        }
        add(Choice(Themes.MATERIAL, Themes.name(Themes.MATERIAL, emptyList()), TerminalThemes.materialColors(wallpaper)))
        settings.importedThemes.asReversed().forEach { add(Choice(it.id, it.name, it.toTheme().colors, it)) }
        val builtIn = if (settings.terminalThemeFollowsSystem) Themes.builtIn.sortedBy { it.dark != wantDark } else Themes.builtIn
        builtIn.forEach { add(Choice(it.id, it.name, it.colors)) }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(),
        containerColor = scheme.surfaceContainer,
    ) {
        LazyVerticalGrid(
            GridCells.Adaptive(150.dp),
            Modifier.navigationBarsPadding(),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, bottom = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    Row(Modifier.fillMaxWidth().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Terminal theme", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                        Box {
                            TextButton(onClick = { importMenu = true }) { Text("Import") }
                            CompyDropdownMenu(importMenu, onDismissRequest = { importMenu = false }) {
                                DropdownMenuItem(text = { Text("From a file") }, onClick = {
                                    importMenu = false
                                    // Theme files have no type Android knows, so any file can be picked.
                                    filePicker.launch(arrayOf("*/*"))
                                })
                                DropdownMenuItem(text = { Text("Paste text") }, onClick = {
                                    importMenu = false
                                    pasting = true
                                })
                            }
                        }
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { app.updateSettings { it.followingSystem(!it.terminalThemeFollowsSystem) } }
                            .padding(start = 4.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Follow light and dark mode", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "Use one theme while your phone is dark and another while it's light",
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                            )
                        }
                        Switch(settings.terminalThemeFollowsSystem, { on -> app.updateSettings { it.followingSystem(on) } })
                    }
                    AnimatedVisibility(
                        settings.terminalThemeFollowsSystem,
                        enter = expandVertically(motion()) + fadeIn(motion(MOTION_SHORT)),
                        exit = shrinkVertically(motion()) + fadeOut(motion(MOTION_SHORT)),
                    ) {
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                            listOf(false to "Dark mode", true to "Light mode").forEachIndexed { i, (light, label) ->
                                SegmentedButton(
                                    selected = editingLight == light,
                                    onClick = { editingLight = light },
                                    shape = SegmentedButtonDefaults.itemShape(i, 2),
                                    label = { Text(label) },
                                )
                            }
                        }
                    }
                    message?.let {
                        Text(it, Modifier.padding(start = 4.dp, top = 4.dp), style = MaterialTheme.typography.bodyMedium, color = if (messageIsError) scheme.error else scheme.primary)
                    }
                    if (settings.importedThemes.isNotEmpty()) {
                        Text(
                            "Hold an imported theme to remove it.",
                            Modifier.padding(start = 4.dp, top = 4.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                }
            }
            items(choices, key = { it.id }) { choice ->
                ThemeCard(
                    choice.name,
                    choice.colors,
                    fonts,
                    settings.improveContrast,
                    selected = choice.id == chosen,
                    onClick = { choose(choice.id) },
                    onLongClick = choice.imported?.let { theme -> { removing = theme } },
                )
            }
        }
    }

    if (pasting) {
        PasteThemeDialog(onDismiss = { pasting = false }) { theme ->
            pasting = false
            addImported(theme)
        }
    }
    removing?.let { theme ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove ${theme.name}?") },
            text = { Text("Panes using it go back to the Rex host's colors.") },
            confirmButton = {
                TextButton(onClick = {
                    removing = null
                    app.updateSettings { s ->
                        s.copy(
                            importedThemes = s.importedThemes.filter { it.id != theme.id },
                            terminalTheme = if (s.terminalTheme == theme.id) Themes.HOST else s.terminalTheme,
                            terminalThemeLight = if (s.terminalThemeLight == theme.id) Themes.HOST else s.terminalThemeLight,
                        )
                    }
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ThemeCard(
    name: String,
    colors: TerminalColors,
    fonts: TerminalFonts,
    improveContrast: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier
            .clip(shape)
            .border(if (selected) 2.dp else 1.dp, if (selected) scheme.primary else scheme.outlineVariant, shape)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        ThemePreview(colors, fonts, improveContrast, Modifier.fillMaxWidth().aspectRatio(1.7f))
        Row(Modifier.fillMaxWidth().heightIn(min = 36.dp).padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                name,
                Modifier.weight(1f),
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) scheme.primary else scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (selected) Icon(Icons.Rounded.Check, "Chosen", Modifier.size(18.dp), tint = scheme.primary)
        }
    }
}

/** A part of the sample: its text, its color as a palette index (or one of the special ones below), and its look. */
private class Span(val text: String, val fg: Int = DEFAULT, val bold: Boolean = false, val bg: Int = NONE)

private const val DEFAULT = -1
private const val NONE = -2
private const val SELECTED = -3
private const val CURSOR = -4

private fun prompt(command: String) = listOf(Span("~/compy", 4, bold = true), Span(" main", 5), Span(" ❯ ", 2), Span(command))

/** What a terminal shows in a short session: prompts, a colored listing, a diff and the sixteen colors. */
private val SAMPLE: List<List<Span>> = listOf(
    prompt("ls"),
    listOf(Span("app", 4, true), Span("  "), Span("docs", 4, true), Span("  "), Span("build.sh", 2, true), Span("  "), Span("README.md", bg = SELECTED)),
    prompt("git diff"),
    listOf(Span("@@ -4,2 +4,2 @@", 6)),
    listOf(Span("-  theme = \"rex\"", 1)),
    listOf(Span("+  theme = \"nord\"", 2)),
    prompt("") + Span(" ", bg = CURSOR),
    (0 until 8).map { Span("   ", bg = it) },
    (8 until 16).map { Span("   ", bg = it) },
)
private const val SAMPLE_COLS = 30

/** Draws the sample in a theme's colors, with the terminal's own font, as a pane would show it. */
@Composable
private fun ThemePreview(colors: TerminalColors, fonts: TerminalFonts, improveContrast: Boolean, modifier: Modifier) {
    val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG) }
    val fill = remember { Paint() }
    Canvas(modifier) {
        val canvas = drawContext.canvas.nativeCanvas
        val palette = colors.palette ?: TerminalColors.BUILTIN_PALETTE
        val bg = if (colors.background != 0) colors.background else 0xFF161616.toInt()
        val fg = if (colors.foreground != 0) colors.foreground else 0xFFE8E8E8.toInt()
        val pad = 8.dp.toPx()
        // JetBrains Mono's letters are six tenths of its size wide; rows take 1.2 times its size.
        val cellW = min((size.width - 2 * pad) / SAMPLE_COLS, (size.height - 2 * pad) / SAMPLE.size / 2f)
        val cellH = cellW * 2f
        paint.textSize = cellW / 0.6f
        val baseline = (cellH - paint.fontMetrics.ascent - paint.fontMetrics.descent) / 2f
        // Not drawColor, which would fill the whole card under its name too.
        fill.color = bg
        canvas.drawRect(0f, 0f, size.width, size.height, fill)
        val chars = CharArray(2)
        SAMPLE.forEachIndexed { r, row ->
            var col = 0
            val top = pad + r * cellH
            for (span in row) {
                val back = when (span.bg) {
                    NONE -> null
                    SELECTED -> if (colors.selectionBackground != 0) colors.selectionBackground else fg
                    CURSOR -> if (colors.cursor != 0) colors.cursor else fg
                    else -> palette[span.bg]
                }
                var ink = when {
                    span.bg == SELECTED && colors.selectionForeground != 0 -> colors.selectionForeground
                    span.bg == SELECTED && colors.selectionBackground == 0 -> bg
                    span.fg == DEFAULT -> fg
                    else -> palette[span.fg]
                }
                if (improveContrast) ink = Contrast.readable(ink, back ?: bg)
                if (back != null) {
                    fill.color = back
                    canvas.drawRect(pad + col * cellW, top, pad + (col + span.text.length) * cellW, top + cellH, fill)
                }
                paint.color = ink
                paint.typeface = if (span.bold) fonts.bold else fonts.regular
                for (ch in span.text) {
                    if (ch != ' ') {
                        chars[0] = ch
                        canvas.drawText(chars, 0, 1, pad + col * cellW, top + baseline, paint)
                    }
                    col++
                }
            }
        }
    }
}

@Composable
private fun PasteThemeDialog(onDismiss: () -> Unit, onImported: (ImportedTheme) -> Unit) {
    var name by remember { mutableStateOf("") }
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Paste a theme") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("A Ghostty theme, or an iTerm .itermcolors file, as text.", style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(name, { name = it.take(ThemeImport.MAX_NAME) }, label = { Text("Name") }, singleLine = true)
                OutlinedTextField(
                    text,
                    {
                        text = it.take(ThemeImport.MAX_BYTES + 1)
                        error = null
                    },
                    label = { Text("Theme") },
                    minLines = 4,
                    maxLines = 8,
                    isError = error != null,
                    supportingText = error?.let { { Text(it) } },
                )
            }
        },
        confirmButton = {
            TextButton(enabled = text.isNotBlank(), onClick = {
                when (val result = ThemeImport.parse(text, name.ifBlank { "Pasted theme" }, newThemeId())) {
                    is ThemeImport.Result.Ok -> onImported(result.theme)
                    is ThemeImport.Result.Failed -> error = result.message
                }
            }) { Text("Import") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private fun newThemeId() = Themes.IMPORTED_PREFIX + UUID.randomUUID()

/** Reads a picked file as a theme, no more of it than a theme could be. */
private fun readThemeFile(context: Context, uri: Uri): ThemeImport.Result = try {
    val resolver = context.contentResolver
    val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
    } ?: "Imported theme"
    val bytes = resolver.openInputStream(uri)?.use { input ->
        val buffer = ByteArray(ThemeImport.MAX_BYTES + 1)
        var total = 0
        while (total < buffer.size) {
            val n = input.read(buffer, total, buffer.size - total)
            if (n < 0) break
            total += n
        }
        buffer.copyOf(total)
    }
    when {
        bytes == null -> ThemeImport.Result.Failed("Couldn't open that file")
        bytes.size > ThemeImport.MAX_BYTES -> ThemeImport.Result.Failed("That file is too large to be a theme")
        else -> ThemeImport.parse(String(bytes, Charsets.UTF_8), name, newThemeId())
    }
} catch (e: Exception) {
    ThemeImport.Result.Failed("Couldn't read that file")
}
