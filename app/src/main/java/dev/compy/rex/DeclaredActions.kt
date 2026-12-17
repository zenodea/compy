package dev.compy.rex

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** One action Compy carries out itself, as Rex is told of it. [args] names each argument and its JSON type. */
internal data class DeclaredAction(
    val name: String,
    val title: String,
    val category: String,
    val args: Map<String, String> = emptyMap(),
)

/**
 * The actions [ClientActions] carries out, which `client.keymap` tells Rex about. Rex keeps the
 * list, so `rex -C <phone> actions` and `client.inspect` show what the phone can do, and
 * `client.perform` asks it for one of them. Rex then also turns down an action not on the list
 * before asking, so every name [ClientActions.parse] knows belongs here. Telling Rex changes no
 * binding: one to an action no one has comes back as a warning, and is kept.
 */
internal object DeclaredActions {
    private const val TAB = "Tab"
    private const val PANE = "Pane"
    private const val COPY = "Copy mode"
    private const val TERMINAL = "Terminal"
    private const val SESSION = "Session"
    private const val APP = "App"
    // Before [all], which uses it while it is made.
    private val SIDES = listOf("left" to "to the left", "right" to "to the right", "up" to "above", "down" to "below")

    val all: List<DeclaredAction> = buildList {
        fun action(name: String, title: String, category: String, vararg args: Pair<String, String>) =
            add(DeclaredAction(name, title, category, args.toMap()))

        action("client.tab.new", "New tab", TAB)
        action("client.tab.close", "Close tab", TAB)
        action("client.tab.close_others", "Close other tabs", TAB)
        action("client.tab.rename", "Rename tab", TAB)
        action("client.tab.mute", "Mute or unmute tab", TAB)
        action("client.tab.next", "Next tab", TAB)
        action("client.tab.previous", "Previous tab", TAB)
        action("client.tab.goto", "Go to tab", TAB, "index" to "integer")
        action("client.tab.move.forward", "Move tab right", TAB)
        action("client.tab.move.backward", "Move tab left", TAB)
        action("client.tab.move", "Move tab", TAB, "offset" to "integer", "delta" to "integer")
        // The names Rex's own methods have, which some configs bind as actions.
        action("session.new_window", "New tab", TAB)
        action("session.close_window", "Close tab", TAB)
        action("session.focus_next_window", "Next tab", TAB)
        action("session.focus_previous_window", "Previous tab", TAB)

        for ((side, where) in SIDES) action("pane.split.$side", "Split with a new pane $where", PANE)
        action("pane.split.auto", "Split pane along its longer side", PANE)
        action("pane.split", "Split pane", PANE, "direction" to "string")
        for ((side, where) in SIDES) action("pane.focus.$side", "Focus the pane $where", PANE)
        action("pane.focus", "Focus the pane beside", PANE, "direction" to "string")
        for ((side, where) in SIDES) action("pane.move.$side", "Move pane $where", PANE)
        action("pane.move", "Move pane", PANE, "direction" to "string")
        action("pane.resize", "Resize pane", PANE, "direction" to "string", "amount" to "integer")
        action("pane.balance", "Balance panes", PANE)
        action("pane.focus_next", "Next pane", PANE)
        action("pane.focus_previous", "Previous pane", PANE)
        action("pane.zoom", "Zoom pane", PANE)
        action("pane.close", "Close pane", PANE)
        action("pane.close_others", "Close other panes", PANE)
        action("pane.rename", "Rename pane", PANE)
        action("pane.float", "Float pane", PANE)
        action("pane.new_floating", "New floating pane", PANE)
        action("pane.minimize_floating", "Minimize floating pane", PANE)
        action("pane.minimize_all_floating", "Minimize all floating panes", PANE)
        action("pane.move_to_new_tab", "Move pane to new tab", PANE)
        action("pane.move_to_tab", "Move pane to tab", PANE, "index" to "integer")
        action("pane.go_to", "Go to anything", PANE)
        action("pane.go_to_directory", "Go to directory", PANE)
        action("pane.insert_path", "Insert path", PANE)
        action("pane.copy_id", "Copy pane ID", PANE)
        action("pane.paste", "Paste into pane", PANE)
        action("pane.send_key", "Send key", PANE, "key" to "string")
        action("session.zoom_block", "Zoom pane", PANE)
        action("session.focus_next_pane", "Next pane", PANE)
        action("session.focus_previous_pane", "Previous pane", PANE)
        action("session.focus_direction", "Focus the pane beside", PANE, "direction" to "string")

        action("pane.copy_mode.enter", "Start copy mode", COPY)
        action("pane.copy_mode.exit", "Leave copy mode", COPY)
        action("pane.copy_mode.yank", "Copy and leave", COPY)
        action("pane.copy_mode.copy_to_line_end", "Copy to the end of the line", COPY)
        action("pane.copy_mode.move", "Move the cursor", COPY, "motion" to "string")
        action("pane.copy_mode.select", "Start a selection", COPY, "kind" to "string")
        action("pane.copy_mode.swap_ends", "Swap the selection's ends", COPY)
        action("pane.copy_mode.search", "Search", COPY, "backward" to "boolean")
        action("pane.copy_mode.search_again", "Search again", COPY, "reverse" to "boolean")
        action("pane.copy_mode.find", "Find a character", COPY, "backward" to "boolean", "till" to "boolean")
        action("pane.copy_mode.find_again", "Find the character again", COPY, "reverse" to "boolean")
        action("pane.copy_mode.count", "Repeat count", COPY, "digit" to "integer")

        action("client.find.open", "Find", TERMINAL)
        action("client.find.next", "Find next", TERMINAL)
        action("client.find.previous", "Find previous", TERMINAL)
        action("client.font.increase", "Larger text", TERMINAL)
        action("client.font.decrease", "Smaller text", TERMINAL)
        action("client.font.reset", "Default text size", TERMINAL)
        action("client.prompt.next", "Next prompt", TERMINAL)
        action("client.prompt.previous", "Previous prompt", TERMINAL)
        action("client.scroll.page_up", "Page up", TERMINAL)
        action("client.scroll.page_down", "Page down", TERMINAL)
        action("client.mode.enter", "Enter key mode", TERMINAL, "name" to "string")
        action("client.mode.exit", "Leave key mode", TERMINAL)

        action("session.new", "New session", SESSION)
        action("session.rename", "Rename session", SESSION)
        action("session.close", "End session", SESSION)
        action("session.next", "Next session", SESSION)
        action("session.previous", "Previous session", SESSION)
        action("session.switch", "Switch session", SESSION)
        action("session.collapse", "Fold session", SESSION)
        action("session.expand", "Unfold session", SESSION)
        action("session.collapse_others", "Fold other sessions", SESSION)

        action("client.palette.toggle", "Commands", APP)
        action("client.overview.toggle", "All windows", APP)
        action("client.sidebar.toggle", "Sessions", APP)
        action("client.sidebar.focus", "Sessions", APP)
        action("client.board.toggle", "Agent board", APP)
        action("client.settings", "Settings", APP)
        action("client.theme.change", "Change theme", APP)
        action("client.shortcuts.edit", "Shortcuts", APP)
        action("client.host.add", "Add server", APP)
        action("client.host.forward_port", "Forward a port", APP)
        action("client.config.reload", "Reload Rex's config", APP)
        action("client.version.copy", "Copy Compy's version", APP)
        action("client.notice.dismiss", "Dismiss notice", APP)
    }

    /** [all] as `client.keymap` takes it in `actions`. */
    fun toJson(): JsonArray = buildJsonArray {
        for (action in all) {
            add(buildJsonObject {
                put("name", action.name)
                put("kind", "client")
                put("title", action.title)
                put("category", action.category)
                // Only the type of each: a value Compy can't use is turned down here, not by Rex.
                if (action.args.isNotEmpty()) {
                    put("args", buildJsonObject {
                        put("type", "object")
                        put("properties", JsonObject(action.args.mapValues { (_, type) -> buildJsonObject { put("type", type) } }))
                    })
                }
            })
        }
    }
}
