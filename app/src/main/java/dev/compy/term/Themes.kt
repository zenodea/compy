package dev.compy.term

import android.content.ComponentCallbacks
import android.content.Context
import android.content.res.Configuration
import dev.compy.data.Settings
import dev.compy.rex.stream.TerminalColors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A terminal theme: its name, the family it belongs to, whether it is dark, and its colors. */
class TerminalTheme(val id: String, val name: String, val family: String, val dark: Boolean, val colors: TerminalColors)

/** The terminal themes Compy has, and the ones the person imported. */
object Themes {
    /** Follows the colors the Rex host gives each terminal. */
    const val HOST = "rex"

    /** Made from the app's own Material You colors. */
    const val MATERIAL = "material"

    const val IMPORTED_PREFIX = "imported:"

    /** The most imported themes kept. */
    const val MAX_IMPORTED = 40

    private const val OPAQUE = 0xFF shl 24

    /** What a terminal shows when no one gave it colors: libghostty's own white on black. */
    val ENGINE_DEFAULT = TerminalColors(0xFFFFFFFF.toInt(), OPAQUE, 0, null, "dark")

    /** Colors 0xRRGGBB made opaque. 0 stays 0 where it means "not set". */
    private fun set(c: Int) = if (c == 0) 0 else c or OPAQUE

    /** Builds a terminal's colors from a theme's: the palette starts as xterm's and takes the theme's entries. */
    fun colors(
        foreground: Int,
        background: Int,
        cursor: Int,
        cursorText: Int,
        selectionBackground: Int,
        selectionForeground: Int,
        palette: Map<Int, Int>,
        dark: Boolean,
    ): TerminalColors {
        val full = TerminalColors.BUILTIN_PALETTE.copyOf()
        for ((i, c) in palette) if (i in 0..255) full[i] = c or OPAQUE
        return TerminalColors(
            foreground or OPAQUE, background or OPAQUE, set(cursor), full, if (dark) "dark" else "light",
            set(selectionBackground), set(selectionForeground), set(cursorText),
        )
    }

    private fun theme(
        id: String, name: String, family: String, dark: Boolean,
        fg: Int, bg: Int, cursor: Int, cursorText: Int, selectionBg: Int, selectionFg: Int,
        vararg ansi: Int,
    ) = TerminalTheme(id, name, family, dark, colors(fg, bg, cursor, cursorText, selectionBg, selectionFg, ansi.withIndex().associate { it.index to it.value }, dark))

    /**
     * Compy's own two, then well-known themes in pairs of dark and light. Their colors are copied
     * from the Ghostty theme files of iTerm2-Color-Schemes (MIT license,
     * github.com/mbadolato/iTerm2-Color-Schemes), named after each line. Ids of themes older
     * builds offered are kept, so a saved choice still finds its theme.
     */
    val builtIn: List<TerminalTheme> = listOf(
        TerminalTheme("amoled", "AMOLED black", "Compy", true, TerminalColors(0xFFE6E6E6.toInt(), OPAQUE, 0xFFFFFFFF.toInt(), null, "dark")),
        theme("paper", "Paper", "Compy", false, 0x24292F, 0xFAFAF8, 0x24292F, 0, 0, 0,
            0x24292F, 0xCF222E, 0x116329, 0x7D4E00, 0x0969DA, 0x8250DF, 0x1B7C83, 0x6E7781, 0x57606A, 0xA40E26, 0x1A7F37, 0x953800, 0x218BFF, 0xA475F9, 0x3192AA, 0x8C959F),
        theme("catppuccin-dark", "Catppuccin dark", "Catppuccin", true, 0xCDD6F4, 0x1E1E2E, 0xF5E0DC, 0x1E1E2E, 0xF5E0DC, 0x1E1E2E,
            0x45475A, 0xF38BA8, 0xA6E3A1, 0xF9E2AF, 0x89B4FA, 0xF5C2E7, 0x94E2D5, 0xBAC2DE, 0x585B70, 0xF7AEC2, 0xC2ECBF, 0xFCD682, 0xAECCFC, 0xF398DA, 0xB1EAE1, 0xA6ADC8), // Catppuccin Mocha
        theme("catppuccin-light", "Catppuccin light", "Catppuccin", false, 0x4C4F69, 0xEFF1F5, 0xDC8A78, 0xEFF1F5, 0xDC8A78, 0xEFF1F5,
            0xBCC0CC, 0xD20F39, 0x40A02B, 0xDF8E1D, 0x1E66F5, 0xEA76CB, 0x179299, 0x5C5F77, 0xACB0BE, 0xE7103F, 0x46B02F, 0xE49931, 0x3878F6, 0xEF95D7, 0x19A1A8, 0x6C6F85), // Catppuccin Latte
        theme("tokyo-night-dark", "Tokyo Night dark", "Tokyo Night", true, 0xC0CAF5, 0x1A1B26, 0xC0CAF5, 0x15161E, 0x33467C, 0xC0CAF5,
            0x15161E, 0xF7768E, 0x9ECE6A, 0xE0AF68, 0x7AA2F7, 0xBB9AF7, 0x7DCFFF, 0xA9B1D6, 0x414868, 0xF7768E, 0x9ECE6A, 0xE0AF68, 0x7AA2F7, 0xBB9AF7, 0x7DCFFF, 0xC0CAF5), // TokyoNight
        theme("tokyo-night-light", "Tokyo Night light", "Tokyo Night", false, 0x3760BF, 0xE1E2E7, 0x3760BF, 0xE1E2E7, 0x99A7DF, 0x3760BF,
            0xE9E9ED, 0xF52A65, 0x587539, 0x8C6C3E, 0x2E7DE9, 0x9854F1, 0x007197, 0x6172B0, 0xA1A6C5, 0xF52A65, 0x587539, 0x8C6C3E, 0x2E7DE9, 0x9854F1, 0x007197, 0x3760BF), // TokyoNight Day
        theme("gruvbox", "Gruvbox dark", "Gruvbox", true, 0xEBDBB2, 0x282828, 0xEBDBB2, 0x282828, 0x665C54, 0xEBDBB2,
            0x282828, 0xCC241D, 0x98971A, 0xD79921, 0x458588, 0xB16286, 0x689D6A, 0xA89984, 0x928374, 0xFB4934, 0xB8BB26, 0xFABD2F, 0x83A598, 0xD3869B, 0x8EC07C, 0xEBDBB2), // Gruvbox Dark
        theme("gruvbox-light", "Gruvbox light", "Gruvbox", false, 0x3C3836, 0xFBF1C7, 0x3C3836, 0xFBF1C7, 0x3C3836, 0xFBF1C7,
            0xFBF1C7, 0xCC241D, 0x98971A, 0xD79921, 0x458588, 0xB16286, 0x689D6A, 0x7C6F64, 0x928374, 0x9D0006, 0x79740E, 0xB57614, 0x076678, 0x8F3F71, 0x427B58, 0x3C3836), // Gruvbox Light
        theme("solarized-dark", "Solarized dark", "Solarized", true, 0x839496, 0x002B36, 0x839496, 0x073642, 0x073642, 0x93A1A1,
            0x073642, 0xDC322F, 0x859900, 0xB58900, 0x268BD2, 0xD33682, 0x2AA198, 0xEEE8D5, 0x335E69, 0xCB4B16, 0x586E75, 0x657B83, 0x839496, 0x6C71C4, 0x93A1A1, 0xFDF6E3), // iTerm2 Solarized Dark
        theme("solarized-light", "Solarized light", "Solarized", false, 0x657B83, 0xFDF6E3, 0x657B83, 0xEEE8D5, 0xEEE8D5, 0x586E75,
            0x073642, 0xDC322F, 0x859900, 0xB58900, 0x268BD2, 0xD33682, 0x2AA198, 0xBBB5A2, 0x002B36, 0xCB4B16, 0x586E75, 0x657B83, 0x839496, 0x6C71C4, 0x93A1A1, 0xFDF6E3), // iTerm2 Solarized Light
        theme("nord", "Nord dark", "Nord", true, 0xD8DEE9, 0x2E3440, 0xECEFF4, 0x282828, 0xECEFF4, 0x4C566A,
            0x3B4252, 0xBF616A, 0xA3BE8C, 0xEBCB8B, 0x81A1C1, 0xB48EAD, 0x88C0D0, 0xE5E9F0, 0x596377, 0xBF616A, 0xA3BE8C, 0xEBCB8B, 0x81A1C1, 0xB48EAD, 0x8FBCBB, 0xECEFF4), // Nord
        theme("nord-light", "Nord light", "Nord", false, 0x414858, 0xE5E9F0, 0x7BB3C3, 0x3B4252, 0xD8DEE9, 0x4C556A,
            0x3B4252, 0xBF616A, 0x96B17F, 0xC5A565, 0x81A1C1, 0xB48EAD, 0x7BB3C3, 0xA5ABB6, 0x4C566A, 0xBF616A, 0x96B17F, 0xC5A565, 0x81A1C1, 0xB48EAD, 0x82AFAE, 0xECEFF4), // Nord Light
        theme("dracula", "Dracula", "Dracula", true, 0xF8F8F2, 0x282A36, 0xF8F8F2, 0x282A36, 0x44475A, 0xFFFFFF,
            0x21222C, 0xFF5555, 0x50FA7B, 0xF1FA8C, 0xBD93F9, 0xFF79C6, 0x8BE9FD, 0xF8F8F2, 0x6272A4, 0xFF6E6E, 0x69FF94, 0xFFFFA5, 0xD6ACFF, 0xFF92DF, 0xA4FFFF, 0xFFFFFF), // Dracula
        theme("one-dark", "One dark", "One", true, 0xABB2BF, 0x21252B, 0xABB2BF, 0x21252B, 0x323844, 0xABB2BF,
            0x21252B, 0xE06C75, 0x98C379, 0xE5C07B, 0x61AFEF, 0xC678DD, 0x56B6C2, 0xABB2BF, 0x767676, 0xE06C75, 0x98C379, 0xE5C07B, 0x61AFEF, 0xC678DD, 0x56B6C2, 0xABB2BF), // Atom One Dark
        theme("one-light", "One light", "One", false, 0x2A2C33, 0xF9F9F9, 0xBBBBBB, 0xFFFFFF, 0xD0DFFC, 0x2A2C33,
            0x000000, 0xDE3E35, 0x3F953A, 0xD2B67C, 0x2F5AF3, 0x950095, 0x3F953A, 0xBBBBBB, 0x000000, 0xDE3E35, 0x3F953A, 0xD2B67C, 0x2F5AF3, 0xA00095, 0x3F953A, 0xFFFFFF), // Atom One Light
        theme("github-dark", "GitHub dark", "GitHub", true, 0xE6EDF3, 0x0D1117, 0x2F81F7, 0x6FC1FF, 0xE6EDF3, 0x0D1117,
            0x484F58, 0xFF7B72, 0x3FB950, 0xD29922, 0x58A6FF, 0xBC8CFF, 0x39C5CF, 0xB1BAC4, 0x6E7681, 0xFFA198, 0x56D364, 0xE3B341, 0x79C0FF, 0xD2A8FF, 0x56D4DD, 0xFFFFFF), // GitHub Dark Default
        theme("github-light", "GitHub light", "GitHub", false, 0x1F2328, 0xFFFFFF, 0x0969DA, 0x3C9CFF, 0x1F2328, 0xFFFFFF,
            0x24292F, 0xCF222E, 0x116329, 0x4D2D00, 0x0969DA, 0x8250DF, 0x1B7C83, 0x6E7781, 0x57606A, 0xA40E26, 0x1A7F37, 0x633C01, 0x218BFF, 0xA475F9, 0x3192AA, 0x8C959F), // GitHub Light Default
        theme("rose-pine-dark", "Rosé Pine dark", "Rosé Pine", true, 0xE0DEF4, 0x191724, 0xE0DEF4, 0x191724, 0x403D52, 0xE0DEF4,
            0x26233A, 0xEB6F92, 0x31748F, 0xF6C177, 0x9CCFD8, 0xC4A7E7, 0xEBBCBA, 0xE0DEF4, 0x6E6A86, 0xEB6F92, 0x31748F, 0xF6C177, 0x9CCFD8, 0xC4A7E7, 0xEBBCBA, 0xE0DEF4), // Rose Pine
        theme("rose-pine-light", "Rosé Pine light", "Rosé Pine", false, 0x575279, 0xFAF4ED, 0x575279, 0xFAF4ED, 0xDFDAD9, 0x575279,
            0xF2E9E1, 0xB4637A, 0x286983, 0xEA9D34, 0x56949F, 0x907AA9, 0xD7827E, 0x575279, 0x9893A5, 0xB4637A, 0x286983, 0xEA9D34, 0x56949F, 0x907AA9, 0xD7827E, 0x575279), // Rose Pine Dawn
        theme("everforest-dark", "Everforest dark", "Everforest", true, 0xD3C6AA, 0x232A2E, 0xE69875, 0x543A48, 0x543A48, 0xD3C6AA,
            0x7A8478, 0xE67E80, 0xA7C080, 0xDBBC7F, 0x7FBBB3, 0xD699B6, 0x83C092, 0xF2EFDF, 0xA6B0A0, 0xF85552, 0x8DA101, 0xDFA000, 0x3A94C5, 0xDF69BA, 0x35A77C, 0xFFFBEF), // Everforest Dark Med
        theme("everforest-light", "Everforest light", "Everforest", false, 0x5C6A72, 0xEFEBD4, 0xF57D26, 0xEAEDC8, 0xEAEDC8, 0x5C6A72,
            0x7A8478, 0xE67E80, 0x9AB373, 0xC1A266, 0x7FBBB3, 0xD699B6, 0x83C092, 0xB2AF9F, 0xA6B0A0, 0xF85552, 0x8DA101, 0xDFA000, 0x3A94C5, 0xDF69BA, 0x35A77C, 0xFFFBEF), // Everforest Light Med
        theme("kanagawa-dark", "Kanagawa dark", "Kanagawa", true, 0xDCD7BA, 0x1F1F28, 0xDCD7BA, 0x1F1F28, 0xDCD7BA, 0x1F1F28,
            0x090618, 0xC34043, 0x76946A, 0xC0A36E, 0x7E9CD8, 0x957FB8, 0x6A9589, 0xC8C093, 0x727169, 0xE82424, 0x98BB6C, 0xE6C384, 0x7FB4CA, 0x938AA9, 0x7AA89F, 0xDCD7BA), // Kanagawa Wave
        theme("kanagawa-light", "Kanagawa light", "Kanagawa", false, 0x545464, 0xF2ECBC, 0x43436C, 0xF2ECBC, 0x545464, 0xF2ECBC,
            0x1F1F28, 0xC84053, 0x6F894E, 0x77713F, 0x4D699B, 0xB35B79, 0x597B75, 0x545464, 0x8A8980, 0xD7474B, 0x6E915F, 0x836F4A, 0x6693BF, 0x624C83, 0x5E857A, 0x43436C), // Kanagawa Lotus
        theme("ayu-dark", "Ayu dark", "Ayu", true, 0xBFBDB6, 0x0B0E14, 0xE6B450, 0x0B0E14, 0x409FFF, 0x0B0E14,
            0x11151C, 0xEA6C73, 0x7FD962, 0xF9AF4F, 0x53BDFA, 0xCDA1FA, 0x90E1C6, 0xC7C7C7, 0x686868, 0xF07178, 0xAAD94C, 0xFFB454, 0x59C2FF, 0xD2A6FF, 0x95E6CB, 0xFFFFFF), // Ayu
        theme("ayu-light", "Ayu light", "Ayu", false, 0x5C6166, 0xF8F9FA, 0xFFAA33, 0xF8F9FA, 0x035BD6, 0xF8F9FA,
            0x000000, 0xEA6C6D, 0x6CBF43, 0xECA944, 0x3199E1, 0x9E75C7, 0x46BA94, 0xBABABA, 0x686868, 0xF07171, 0x86B300, 0xF2AE49, 0x399EE6, 0xA37ACC, 0x4CBF99, 0xD1D1D1), // Ayu Light
        theme("monokai-pro-dark", "Monokai Pro dark", "Monokai Pro", true, 0xFCFCFA, 0x2D2A2E, 0xC1C0C0, 0x8E8D8D, 0x5B595C, 0xFCFCFA,
            0x2D2A2E, 0xFF6188, 0xA9DC76, 0xFFD866, 0xFC9867, 0xAB9DF2, 0x78DCE8, 0xFCFCFA, 0x727072, 0xFF6188, 0xA9DC76, 0xFFD866, 0xFC9867, 0xAB9DF2, 0x78DCE8, 0xFCFCFA), // Monokai Pro
        theme("monokai-pro-light", "Monokai Pro light", "Monokai Pro", false, 0x29242A, 0xFAF4F2, 0x706B6E, 0xA39EA1, 0xBFB9BA, 0x29242A,
            0xFAF4F2, 0xE14775, 0x269D69, 0xCC7A0A, 0xE16032, 0x7058BE, 0x1C8CA8, 0x29242A, 0xA59FA0, 0xE14775, 0x269D69, 0xCC7A0A, 0xE16032, 0x7058BE, 0x1C8CA8, 0x29242A), // Monokai Pro Light
        theme("night-owl-dark", "Night Owl dark", "Night Owl", true, 0xD6DEEB, 0x011627, 0x7E57C2, 0xFFFFFF, 0x5F7E97, 0xDFE5EE,
            0x011627, 0xEF5350, 0x22DA6E, 0xADDB67, 0x82AAFF, 0xC792EA, 0x21C7A8, 0xFFFFFF, 0x575656, 0xEF5350, 0x22DA6E, 0xFFEB95, 0x82AAFF, 0xC792EA, 0x7FDBCA, 0xFFFFFF), // Night Owl
        theme("night-owl-light", "Night Owl light", "Night Owl", false, 0x403F53, 0xFBFBFB, 0x403F53, 0xF6F6F6, 0xE0E0E0, 0x403F53,
            0x403F53, 0xDE3D3B, 0x08916A, 0xE0AF02, 0x288ED7, 0xD6438A, 0x2AA298, 0xBDBDBD, 0x989FB1, 0xDE3D3B, 0x08916A, 0xDAAA01, 0x288ED7, 0xD6438A, 0x2AA298, 0xF0F0F0), // Light Owl
        theme("tomorrow-dark", "Tomorrow dark", "Tomorrow", true, 0xC5C8C6, 0x1D1F21, 0xC5C8C6, 0x1D1F21, 0x373B41, 0xC5C8C6,
            0x000000, 0xCC6666, 0xB5BD68, 0xF0C674, 0x81A2BE, 0xB294BB, 0x8ABEB7, 0xFFFFFF, 0x4C4C4C, 0xCC6666, 0xB5BD68, 0xF0C674, 0x81A2BE, 0xB294BB, 0x8ABEB7, 0xFFFFFF), // Tomorrow Night
        theme("tomorrow-light", "Tomorrow light", "Tomorrow", false, 0x4D4D4C, 0xFFFFFF, 0x4D4D4C, 0xFFFFFF, 0xD6D6D6, 0x4D4D4C,
            0x000000, 0xC82829, 0x718C00, 0xEAB700, 0x4271AE, 0x8959A8, 0x3E999F, 0xBFBFBF, 0x000000, 0xC82829, 0x718C00, 0xEAB700, 0x4271AE, 0x8959A8, 0x3E999F, 0xFFFFFF), // Tomorrow
        theme("apple-dark", "Apple dark", "Apple", true, 0xFFFFFF, 0x1E1E1E, 0x98989D, 0xFFFFFF, 0x3F638B, 0xFFFFFF,
            0x1A1A1A, 0xCC372E, 0x26A439, 0xCDAC08, 0x0869CB, 0x9647BF, 0x479EC2, 0x98989D, 0x464646, 0xFF453A, 0x32D74B, 0xFFD60A, 0x0A84FF, 0xBF5AF2, 0x76D6FF, 0xFFFFFF), // Apple System Colors
        theme("apple-light", "Apple light", "Apple", false, 0x000000, 0xFEFFFF, 0x98989D, 0xFFFFFF, 0xABD8FF, 0x000000,
            0x1A1A1A, 0xCC372E, 0x26A439, 0xCDAC08, 0x0869CB, 0x9647BF, 0x479EC2, 0x98989D, 0x464646, 0xFF453A, 0x32D74B, 0xE5BC00, 0x0A84FF, 0xBF5AF2, 0x69C9F2, 0xFFFFFF), // Apple System Colors Light
    )

    fun find(id: String, imported: List<ImportedTheme>): TerminalTheme? =
        if (id.startsWith(IMPORTED_PREFIX)) imported.firstOrNull { it.id == id }?.toTheme() else builtIn.firstOrNull { it.id == id }

    fun name(id: String, imported: List<ImportedTheme>): String = when (id) {
        HOST -> "Match the Rex host"
        MATERIAL -> "Material You"
        else -> find(id, imported)?.name ?: "Match the Rex host"
    }

    fun ImportedTheme.toTheme(): TerminalTheme {
        val dark = Contrast.luminance(background) < 0.4
        return TerminalTheme(
            id, name, "Imported", dark,
            colors(foreground, background, cursor, cursorText, selectionBackground, selectionForeground, palette, dark),
        )
    }
}

/** Only Match terminal follows the current pane. Removed imports fall back to Compy. */
fun Settings.appPalette(terminal: TerminalColors?): TerminalColors? = when (appColors) {
    "host" -> terminal
    "compy", "wallpaper" -> null
    else -> Themes.find(appColors, importedThemes)?.colors
}

/** The theme in use now: the light one while the phone is light, when one was chosen for each. */
fun Settings.terminalThemeId(systemDark: Boolean): String =
    if (terminalThemeFollowsSystem && !systemDark) terminalThemeLight else terminalTheme

/**
 * These settings with a theme for each mode turned on or off. Turned on with nothing yet chosen
 * for light mode, light mode starts with the light one of the theme in use, or the same theme
 * when it has none, so turning it on doesn't change what's on screen to something unrelated.
 */
fun Settings.followingSystem(on: Boolean): Settings {
    if (!on || terminalThemeLight != Themes.HOST) return copy(terminalThemeFollowsSystem = on)
    val current = Themes.builtIn.firstOrNull { it.id == terminalTheme }
    val light = current?.let { c -> Themes.builtIn.firstOrNull { it.family == c.family && !it.dark } }
    return copy(terminalThemeFollowsSystem = true, terminalThemeLight = light?.id ?: terminalTheme)
}

/** Whether the phone is in dark mode, kept current as that changes. */
fun systemDarkMode(context: Context): StateFlow<Boolean> {
    val app = context.applicationContext
    fun dark(c: Configuration) = c.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    val flow = MutableStateFlow(dark(app.resources.configuration))
    app.registerComponentCallbacks(object : ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: Configuration) {
            flow.value = dark(newConfig)
        }

        @Deprecated("Deprecated in Java")
        override fun onLowMemory() = Unit
    })
    return flow.asStateFlow()
}
