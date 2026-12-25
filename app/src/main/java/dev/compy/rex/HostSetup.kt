package dev.compy.rex

import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.GZIPOutputStream

/**
 * The line in a host's init.lua that loads compy.lua. It is a pcall because a config whose dofile
 * fails loses every action it defines, which matters when one init.lua is shared between machines
 * and only some of them have compy.lua.
 */
const val COMPY_LUA_LINE = """pcall(dofile, os.getenv("HOME") .. "/.config/rex/compy.lua")"""

/**
 * A shell command that sets a host up for agent chat. It writes [lua] to ~/.config/rex/compy.lua,
 * adds [COMPY_LUA_LINE] to init.lua unless that already names compy.lua, and reloads Rex's config.
 * Running it again replaces compy.lua and changes nothing else.
 *
 * It uses only what sh, bash, zsh and fish share. The file travels as gzipped base64 in short
 * lines, so pasting it into a terminal can't change it.
 */
fun hostSetupCommand(lua: ByteArray): String {
    val payload = gzipBase64(lua)
    return listOf(
        "mkdir -p ~/.config/rex",
        "echo '$payload' | base64 -d | gunzip > ~/.config/rex/compy.lua",
        // The blank line first keeps the new line off a last line that has no newline of its own.
        """grep -q 'compy\.lua' ~/.config/rex/init.lua 2>/dev/null || printf '\n%s\n' '$COMPY_LUA_LINE' >> ~/.config/rex/init.lua""",
        "rex config reload",
    ).joinToString("\n")
}

/** Gzipped base64 in short lines, which survives a paste and a shell's single quotes. */
private fun gzipBase64(bytes: ByteArray): String {
    val zipped = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(bytes) } }.toByteArray()
    return Base64.getMimeEncoder(76, "\n".toByteArray()).encodeToString(zipped)
}

/** The label of the hidden terminal that runs [hostInstallScript], which the app leaves out of its lists. */
const val HOST_INSTALL_LABEL = "Compy chat setup"

/** Where [hostInstallScript] can stop, each named in its last line of output. */
enum class InstallStep(val word: String) {
    Home("home"),
    Folder("folder"),
    Write("write"),
    Config("config"),
    Reload("reload"),
}

/** How a run of [hostInstallScript] ended, read from what it printed. */
sealed interface InstallOutcome {
    data object Done : InstallOutcome
    data class Failed(val step: InstallStep?) : InstallOutcome
    /** It printed no last line, so it never ran or was stopped: there is no /bin/sh, say. */
    data object Unknown : InstallOutcome
}

private const val INSTALL_MARK = "compy-setup:"

/**
 * The same setup as [hostSetupCommand], as a script the app runs on the host itself with
 * `/bin/sh -c SCRIPT sh [INIT [HOME]]`, in a terminal nobody sees. INIT is the init.lua the
 * server says it reads, which may not be the usual one. HOME is the home folder the server itself
 * has, where [COMPY_LUA_LINE] looks: Rex starts a terminal with the account's home, which can
 * differ from the server's when the server was started with a HOME of its own. Either may be
 * empty, for the usual place. Both come in as arguments so that nothing the server sent becomes
 * part of the script. The last line the script prints says how it went, since a hidden
 * terminal's exit code doesn't reach the app; [parseInstallOutput] reads it.
 *
 * compy.lua is written beside itself first and then moved into place, so a failed write never
 * leaves half a file for Rex to load.
 */
fun hostInstallScript(lua: ByteArray): String {
    val payload = gzipBase64(lua)
    // Both go between single quotes, which nothing inside them may end.
    check('\'' !in payload && '\'' !in COMPY_LUA_LINE)
    // Trimmed before the payload goes in, whose lines start at the margin.
    return $$"""
        fail() { printf '\n$$INSTALL_MARK failed %s\n' "$1"; exit 1; }
        home="${2:-${HOME:-}}"
        [ -n "$home" ] || fail $${InstallStep.Home.word}
        dir="$home/.config/rex"
        init="${1:-$dir/init.lua}"
        mkdir -p "$dir" || fail $${InstallStep.Folder.word}
        tmp="$dir/.compy.lua.$$"
        trap 'rm -f "$tmp" "$tmp.b64"' EXIT
        printf '%s\n' 'PAYLOAD' > "$tmp.b64" || fail $${InstallStep.Write.word}
        { base64 -d < "$tmp.b64" 2>/dev/null || base64 -D < "$tmp.b64"; } | gunzip > "$tmp" || fail $${InstallStep.Write.word}
        [ "$(wc -c < "$tmp" | tr -d ' \t')" = "$${lua.size}" ] || fail $${InstallStep.Write.word}
        mv -f "$tmp" "$dir/compy.lua" || fail $${InstallStep.Write.word}
        if ! grep -q 'compy\.lua' "$init" 2>/dev/null; then
          { mkdir -p "$(dirname "$init")" && printf '\n%s\n' '$$COMPY_LUA_LINE' >> "$init"; } || fail $${InstallStep.Config.word}
        fi
        rex=rex
        [ -x "${REX_BIN_DIR:-}/rex" ] && rex="$REX_BIN_DIR/rex"
        "$rex" config reload || fail $${InstallStep.Reload.word}
        printf '\n$$INSTALL_MARK ok\n'
    """.trimIndent().replace("'PAYLOAD'", "'$payload'")
}

/** How [hostInstallScript] ended, from its terminal's text. The last line it marked counts. */
fun parseInstallOutput(text: String): InstallOutcome {
    val line = text.lineSequence().map { it.trim() }.lastOrNull { it.startsWith(INSTALL_MARK) } ?: return InstallOutcome.Unknown
    val words = line.removePrefix(INSTALL_MARK).trim().split(' ')
    return when (words.firstOrNull()) {
        "ok" -> InstallOutcome.Done
        "failed" -> InstallOutcome.Failed(InstallStep.entries.firstOrNull { it.word == words.getOrNull(1) })
        else -> InstallOutcome.Unknown
    }
}
