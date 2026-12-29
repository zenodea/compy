package dev.compy.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** How a session's terminals get their size. */
enum class SizeMode {
    /** Compy takes the terminals over while in the foreground and fits them to this screen. */
    TakeOver,

    /** Terminals keep the size another device gave them, and Compy scales them to fit. */
    Keep,
}

/** The picture a host goes by. The same twelve as Renux, saved under the same names in lower case. */
enum class HostIcon(val label: String) {
    Laptop("Laptop"),
    Desktop("Desktop"),
    Server("Server"),
    Cloud("Cloud"),
    Storage("Storage"),
    Board("Dev board"),
    Router("Router"),
    Phone("Phone"),
    Home("Home"),
    Work("Work"),
    Game("Gaming"),
    Lab("Lab");

    val saved: String get() = name.lowercase()

    companion object {
        /** A host with no icon chosen is a server, as every host a phone reaches is another machine. */
        fun of(saved: String?): HostIcon = entries.firstOrNull { it.saved == saved } ?: Server
    }
}

/** What the agent board's cards are listed under. */
enum class Grouping { None, Session, Host }

@Serializable
data class SavedServer(val id: String, val label: String, val url: String, /** A [HostIcon]'s saved name, or null for the usual one. */ val icon: String? = null)

/** The list with one of its entries a place earlier or later, or as it was when that place doesn't exist. */
fun <T> List<T>.moved(index: Int, forward: Boolean): List<T> {
    val to = if (forward) index + 1 else index - 1
    if (index !in indices || to !in indices) return this
    return toMutableList().also { it.add(to, it.removeAt(index)) }
}

@Serializable
data class KeyDef(
    /** One of `key`, `sticky`, `text`, `paste`, `keyboard`, `insert`. */
    val kind: String,
    val label: String,
    val icon: String? = null,
    /** Rex key name, or the modifier name for `sticky`. */
    val key: String = "",
    val mods: String = "",
    /** Literal text to send for `text`. */
    val text: String = "",
    /** Press Enter after typing `text`, so a key can run a whole command. */
    val thenEnter: Boolean = false,
)

/** A host's colors, saved so the app looks right before it reconnects. */
@Serializable
data class SavedTheme(val foreground: Int, val background: Int, val cursor: Int, val ansi: List<Int>, val scheme: String? = null)

@Serializable
data class Settings(
    /** Match the terminal ("host"), use "wallpaper" or "compy", or pin a built-in or imported palette. */
    val appColors: String = "host",
    val hostThemes: Map<String, SavedTheme> = emptyMap(),
    /** The key each SSH host was trusted with, by the name OpenSSH would know the host as. */
    val sshHostKeys: Map<String, String> = emptyMap(),
    val themeMode: String = "system",
    val dynamicColor: Boolean = true,
    val amoled: Boolean = false,
    /** "relaxed" draws rounded panes with gaps; "tight" packs them edge to edge like tmux. Only Compy sees this. */
    val paneLayout: String = "relaxed",
    val terminalTheme: String = "rex",
    val fontSizeSp: Float = 13f,
    /** Text sizes set by pinching a pane, by block. A pane without one uses [fontSizeSp]. */
    val paneFontSizes: Map<String, Float> = emptyMap(),
    val customFontPath: String? = null,
    /** Moves text colors that are too close to their background until they can be read. */
    val improveContrast: Boolean = true,
    /** Row height as a multiple of the font's own. */
    val lineHeight: Float = 1f,
    /** Extra room between letters, in dp. */
    val letterSpacing: Float = 0f,
    /** The cursor until a program asks for another: `block`, `bar` or `underline`. `program`, the old default, is a block. */
    val cursorStyle: String = "program",
    val cursorBlink: Boolean = true,
    /** Thickness of a bar or underline cursor, in dp. */
    val cursorWidth: Float = 2f,
    val ligatures: Boolean = false,
    /** A tap on the line being typed moves the cursor there. */
    val tapMovesCursor: Boolean = true,
    /** Ask before pasting several lines into a program that would run each as it arrives. */
    val pasteWarning: Boolean = true,
    /** How the agent board grouped its cards before it could group by host. Read through [boardGroup]. */
    val boardBySession: Boolean = false,
    /** The agent board lists each column's cards under the names of their sessions or hosts. Null until chosen. */
    val boardGrouping: Grouping? = null,
    /** Agent panes last seen as a chat rather than a terminal, by block. */
    val chatPanes: Set<String> = emptySet(),
    /** Keep the screen on while an agent in a pane on screen is working. */
    val keepScreenOn: Boolean = false,
    /** Messages sent from the composer, newest first, to send again. */
    val composerHistory: List<String> = emptyList(),
    /** Messages saved in the composer to use again. */
    val snippets: List<String> = emptyList(),
    /** Folders gone to with Go to Directory, newest first, to go to again. */
    val recentFolders: List<String> = emptyList(),
    /** The command that opens a file in an editor on the host, from a file's preview. */
    val editorCommand: String = "nvim",
    val biometricLock: Boolean = true,
    val blockScreenshots: Boolean = false,
    val keyBarPages: List<List<KeyDef>> = DefaultKeyBar.pages,
    val sizeModes: Map<String, SizeMode> = emptyMap(),
    val collapsedSessions: Set<String> = emptySet(),
    /** Sessions shown one pane at a time, each filling the screen. Only Compy sees this. */
    val zoomedSessions: Set<String> = emptySet(),
    val activityMode: Boolean = false,
    /** Browse one session at a time without changing the active Rex window. */
    val folderMode: Boolean = false,
    val composerSendsEnter: Boolean = true,
    /** Stay connected in the background and notify when an agent needs attention. */
    val backgroundAlerts: Boolean = true,
    val askedNotificationPermission: Boolean = false,
    val askedBatteryExemption: Boolean = false,
    val lastServerId: String? = null,
    val lastSessionId: String? = null,
    /** A tap on a terminal never brings up the keyboard; the keyboard button does. */
    val openKeyboardManually: Boolean = false,
    /** The keyboard comes back up on returning to a terminal. */
    val keepKeyboardOpen: Boolean = false,
    /** Windows whose panes raise no attention marks, alerts or notifications here, by window. */
    val mutedTabs: Set<String> = emptySet(),
    /** Local Sessions ordering only, keyed by host, session and window. */
    val pinnedWindows: Set<String> = emptySet(),
    /** Small vibrations on keys, switches, drags and the like. */
    val haptics: Boolean = true,
    /** The terminal theme while the phone is light, used when [terminalThemeFollowsSystem]. [terminalTheme] is the dark one then. */
    val terminalThemeLight: String = "rex",
    val terminalThemeFollowsSystem: Boolean = false,
    /** Themes imported from Ghostty or iTerm files, newest last. */
    val importedThemes: List<dev.compy.term.ImportedTheme> = emptyList(),
    /** How long a blinking cursor stays shown, and then hidden, in milliseconds. */
    val cursorBlinkMs: Int = 530,
    /** Send large photos as smaller copies, which is plenty for an agent to read. */
    val shrinkPhotos: Boolean = false,
    /** Offer a screenshot taken in the last few minutes where photos are added. Needs the photos permission. */
    val suggestScreenshots: Boolean = false,
)

/** How the agent board groups its cards, which an older build saved as only whether it grouped by session. */
val Settings.boardGroup: Grouping get() = boardGrouping ?: if (boardBySession) Grouping.Session else Grouping.None

/** The most entries kept of anything remembered per pane, session or server. */
const val MAX_REMEMBERED = 200

const val MAX_RECENT_FOLDERS = 12

private fun <K, V> Map<K, V>.newest(limit: Int): Map<K, V> = if (size <= limit) this else entries.drop(size - limit).associate { it.toPair() }
private fun <T> Set<T>.newest(limit: Int): Set<T> = if (size <= limit) this else drop(size - limit).toSet()

/**
 * These settings with everything that is remembered per pane, session or server kept to the
 * newest few. Panes and sessions come and go for as long as the app is used, and what was
 * remembered about the ones long gone would otherwise stay in the settings file for good.
 */
fun Settings.bounded(): Settings {
    val over = sizeModes.size > MAX_REMEMBERED || collapsedSessions.size > MAX_REMEMBERED || zoomedSessions.size > MAX_REMEMBERED || paneFontSizes.size > MAX_REMEMBERED ||
        chatPanes.size > MAX_REMEMBERED || hostThemes.size > MAX_REMEMBERED || composerHistory.size > 30 || snippets.size > 50 ||
        recentFolders.size > MAX_RECENT_FOLDERS || mutedTabs.size > MAX_REMEMBERED || pinnedWindows.size > MAX_REMEMBERED
    val retired = keyBarPages.any { page -> page.any { it.kind == "composer" } }
    if (!over && !retired) return this
    return copy(
        keyBarPages = if (retired) keyBarPages.map { page -> page.filterNot { it.kind == "composer" } } else keyBarPages,
        sizeModes = sizeModes.newest(MAX_REMEMBERED),
        collapsedSessions = collapsedSessions.newest(MAX_REMEMBERED),
        zoomedSessions = zoomedSessions.newest(MAX_REMEMBERED),
        paneFontSizes = paneFontSizes.newest(MAX_REMEMBERED),
        chatPanes = chatPanes.newest(MAX_REMEMBERED),
        hostThemes = hostThemes.newest(MAX_REMEMBERED),
        composerHistory = composerHistory.take(30),
        snippets = snippets.take(50),
        mutedTabs = mutedTabs.newest(MAX_REMEMBERED),
        pinnedWindows = pinnedWindows.newest(MAX_REMEMBERED),
        recentFolders = recentFolders.take(MAX_RECENT_FOLDERS),
    )
}

object DefaultKeyBar {
    val catalog: List<KeyDef> = listOf(
        KeyDef("key", "esc", key = "escape"),
        KeyDef("sticky", "ctrl", key = "ctrl"),
        KeyDef("sticky", "opt", key = "alt"),
        KeyDef("sticky", "shift", key = "shift"),
        KeyDef("key", "tab", key = "tab"),
        KeyDef("key", "←", icon = "left", key = "arrow_left"),
        KeyDef("key", "↓", icon = "down", key = "arrow_down"),
        KeyDef("key", "↑", icon = "up", key = "arrow_up"),
        KeyDef("key", "→", icon = "right", key = "arrow_right"),
        KeyDef("key", "home", key = "home"),
        KeyDef("key", "end", key = "end"),
        KeyDef("key", "pgup", key = "page_up"),
        KeyDef("key", "pgdn", key = "page_down"),
        KeyDef("key", "del", key = "delete"),
        KeyDef("key", "⌫", icon = "backspace", key = "backspace"),
        KeyDef("key", "⏎", icon = "enter", key = "enter"),
        KeyDef("paste", "Paste", icon = "paste"),
        KeyDef("text", "/", text = "/"),
        KeyDef("text", "|", text = "|"),
        KeyDef("text", "-", text = "-"),
        KeyDef("text", "~", text = "~"),
        KeyDef("key", "^C", key = "key_c", mods = "ctrl"),
        KeyDef("key", "^D", key = "key_d", mods = "ctrl"),
        KeyDef("key", "^Z", key = "key_z", mods = "ctrl"),
        KeyDef("key", "⇧⇥", key = "tab", mods = "shift"),
        KeyDef("prompt", "Previous prompt", icon = "prompt-up", key = "-1"),
        KeyDef("prompt", "Next prompt", icon = "prompt-down", key = "1"),
        KeyDef("insert", "Attach", icon = "attach"),
    )

    /** A plain name and group for a key, shown in the editor. */
    data class Info(val name: String, val group: String)

    fun info(def: KeyDef): Info = when (def.label) {
        "esc" -> Info("Escape", "Essentials")
        "tab" -> Info("Tab", "Essentials")
        "⏎" -> Info("Enter", "Essentials")
        "⌫" -> Info("Backspace", "Essentials")
        "del" -> Info("Delete", "Essentials")
        "Paste" -> Info("Paste", "Essentials")
        "Attach" -> Info("Photo or file", "Essentials")
        "ctrl" -> Info("Control (latches)", "Modifiers")
        "opt" -> Info("Option (latches)", "Modifiers")
        "shift" -> Info("Shift (latches)", "Modifiers")
        "←" -> Info("Left", "Movement")
        "↓" -> Info("Down", "Movement")
        "↑" -> Info("Up", "Movement")
        "→" -> Info("Right", "Movement")
        "home" -> Info("Home", "Movement")
        "end" -> Info("End", "Movement")
        "pgup" -> Info("Page up", "Movement")
        "pgdn" -> Info("Page down", "Movement")
        "Previous prompt" -> Info("Previous prompt", "Movement")
        "Next prompt" -> Info("Next prompt", "Movement")
        "^C" -> Info("Control-C", "Shortcuts")
        "^D" -> Info("Control-D", "Shortcuts")
        "^Z" -> Info("Control-Z", "Shortcuts")
        "⇧⇥" -> Info("Shift-Tab", "Shortcuts")
        "/", "|", "-", "~" -> Info("Types ${def.label}", "Symbols")
        else -> when (def.kind) {
            "text" -> Info("Types ${def.text.take(24)}" + if (def.thenEnter) ", then Enter" else "", "Custom")
            else -> Info(listOf(def.mods, def.key.removePrefix("key_").removePrefix("digit_")).filter { it.isNotEmpty() }.joinToString("+"), "Custom")
        }
    }

    val groups = listOf("Essentials", "Modifiers", "Movement", "Shortcuts", "Symbols")

    private fun pick(vararg labels: String) = labels.map { l -> catalog.first { it.label == l } }

    val pages: List<List<KeyDef>> = listOf(
        pick("esc", "ctrl", "opt", "tab", "←", "↓", "↑", "→"),
        pick("Paste", "^C", "^D", "⇧⇥", "/", "|", "-", "~"),
        pick("home", "end", "pgup", "pgdn", "del", "shift", "Previous prompt", "Next prompt"),
    )
}

// A settings file that can't be read is replaced by an empty one. Without this the app would
// stop at every start until its data was cleared by hand.
private val Context.store: DataStore<Preferences> by preferencesDataStore(
    "compy",
    corruptionHandler = androidx.datastore.core.handlers.ReplaceFileCorruptionHandler { androidx.datastore.preferences.core.emptyPreferences() },
)

/** Saves servers and settings as JSON in one small preferences file. */
class SettingsStore(private val context: Context) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        // A value this build doesn't know, such as one a newer build saved, becomes that
        // setting's default. Without this it made everything unreadable.
        coerceInputValues = true
    }
    private val serversKey = stringPreferencesKey("servers")
    private val settingsKey = stringPreferencesKey("settings")

    val servers: Flow<List<SavedServer>> = context.store.data.map { prefs -> decode<List<SavedServer>>(prefs[serversKey]).orEmpty() }

    val settings: Flow<Settings> = context.store.data.map { prefs ->
        (decode<Settings>(prefs[settingsKey]) ?: Settings()).bounded()
    }

    suspend fun updateServers(change: (List<SavedServer>) -> List<SavedServer>) {
        context.store.edit { prefs -> prefs.change(serversKey, emptyList(), change) }
    }

    suspend fun updateSettings(change: (Settings) -> Settings) {
        context.store.edit { prefs -> prefs.change(settingsKey, Settings()) { change(it).bounded() } }
    }

    private inline fun <reified T> decode(text: String?): T? = text?.let { runCatching { json.decodeFromString<T>(it) }.getOrNull() }

    /**
     * Saves a change to what's stored under [key]. What's stored but can't be read is about to be
     * replaced by [fallback], which would lose every server or setting for good, so it's kept
     * under a second key first, where it can be recovered from.
     */
    private inline fun <reified T> MutablePreferences.change(key: Preferences.Key<String>, fallback: T, change: (T) -> T) {
        val stored = this[key]
        val current = decode<T>(stored)
        if (stored != null && current == null) this[stringPreferencesKey("${key.name}-unreadable")] = stored
        this[key] = json.encodeToString(change(current ?: fallback))
    }
}
