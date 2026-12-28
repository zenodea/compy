package dev.compy.rex

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import dev.compy.rex.files.detail
import dev.compy.rex.agent.TranscriptFeed

/**
 * Sets the computer running Rex up for agent chat with one tap: it runs [hostInstallScript] there
 * in a terminal that no window shows, reads how it went, closes the terminal, and checks that the
 * chat's action answers.
 *
 * The terminal is made in the pane's own session on the pane's own server, so it runs on the
 * machine whose Rex config serves the action and whose files the action reads. Nothing is typed
 * into it and its output is only read back once, at the end.
 */
class HostInstall(
    private val connection: ServerConnection,
    private val scope: CoroutineScope,
    /** compy.lua as the app carries it. Only this goes into the script. */
    private val lua: () -> ByteArray,
) {
    sealed interface State {
        data object Idle : State
        data object Running : State
        data class Failed(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()
    private var job: Job? = null

    /**
     * Sets up the host of [sessionId], unless that is under way already, and checks the result
     * through the agent pane [blockId]. [onDone] runs once the chat can read.
     */
    fun start(sessionId: String, blockId: String, onDone: () -> Unit) {
        if (job?.isActive == true) return
        _state.value = State.Running
        job = scope.launch {
            val failure = try {
                // Null is success here, so whether it finished in time is kept apart.
                var finished = false
                val failure = withTimeoutOrNull(TOTAL_MS) { install(sessionId, blockId).also { finished = true } }
                if (finished) failure else "The setup took too long on that computer."
            } catch (e: CancellationException) {
                throw e
            } catch (e: RexError) {
                e.message?.takeIf { it.isNotBlank() } ?: "The server refused the setup."
            } catch (e: Exception) {
                "The setup failed: ${e.message ?: e.javaClass.simpleName}"
            }
            _state.value = if (failure == null) State.Idle else State.Failed(failure)
            if (failure == null) onDone()
        }
    }

    /** Null once the chat's action answers, otherwise what went wrong, for people. */
    private suspend fun install(sessionId: String, blockId: String): String? {
        val script = hostInstallScript(withContext(Dispatchers.IO) { lua() })
        val init = configPath(sessionId)
        // Rex on Windows names its config with a drive letter, and there is no /bin/sh to run the script.
        if (init != null && WINDOWS_PATH.containsMatchIn(init)) return "That computer runs Windows, where this setup can't run."
        val home = homeOf(sessionId, blockId)
        val created = connection.callInSession(sessionId, "session.new_block", buildJsonObject {
            put("session_id", sessionId)
            put("flavor", "com.superlogical.terminal.shell")
            put("label", HOST_INSTALL_LABEL)
            put("options", buildJsonObject {
                put("shell", "none")
                put("command", buildJsonArray {
                    add("/bin/sh")
                    add("-c")
                    add(script)
                    add("sh")
                    add(init.orEmpty())
                    add(home.orEmpty())
                })
                // It stays after the script ends, so its output can still be read.
                put("exit", buildJsonObject { put("on_completion", false) })
                put("size", buildJsonObject {
                    put("columns", 200)
                    put("rows", 50)
                })
            })
        }).obj()
        val block = created?.get("block_id").str() ?: return "The server didn't start the setup."
        val output = try {
            awaitExit(sessionId, block)
            terminalText(sessionId, block)
        } finally {
            withContext(NonCancellable) {
                runCatching { connection.callInSession(sessionId, "block.close", ids(sessionId, block)) }
            }
        }
        return when (val outcome = parseInstallOutput(output)) {
            InstallOutcome.Done -> verify(sessionId, blockId)
            is InstallOutcome.Failed -> failureMessage(outcome.step, lastWords(output))
            InstallOutcome.Unknown -> "The setup didn't run on that computer, which needs /bin/sh." + detail(lastWords(output))
        }
    }

    /** The init.lua the server reads, when it says, as an absolute path. */
    private suspend fun configPath(sessionId: String): String? = runCatching {
        connection.callInSession(sessionId, "client.keymap", JsonObject(emptyMap())).obj()
            ?.get("config").obj()?.get("path").str()
            ?.takeIf { it.startsWith("/") || WINDOWS_PATH.containsMatchIn(it) }
    }.getOrNull()

    /** The server's own home folder, as the pane's terminal inherited it, which compy.lua's line in init.lua uses. */
    private suspend fun homeOf(sessionId: String, blockId: String): String? = runCatching {
        connection.callInSession(sessionId, "$TERMINAL.process", ids(sessionId, blockId) { put("args", JsonObject(emptyMap())) }).obj()
            ?.get("home").str()?.takeIf { it.startsWith("/") }
    }.getOrNull()

    /** Waits for the script to end. A terminal that is gone has ended too. */
    private suspend fun awaitExit(sessionId: String, block: String) {
        while (true) {
            delay(POLL_MS)
            val process = try {
                connection.callInSession(sessionId, "$TERMINAL.process", ids(sessionId, block) { put("args", JsonObject(emptyMap())) }).obj()
            } catch (e: RexError) {
                if (e.code == "not_found") return
                throw e
            }
            if (process?.get("last_exit").obj() != null) return
        }
    }

    private suspend fun terminalText(sessionId: String, block: String): String = runCatching {
        connection.callInSession(sessionId, "$TERMINAL.format", ids(sessionId, block) {
            put("args", buildJsonObject {
                put("format", "text")
                put("trim", true)
                put("unwrap", true)
            })
        }).obj()?.get("content").str().orEmpty().takeLast(MAX_OUTPUT)
    }.getOrDefault("")

    /** The script said it was done, which counts once Rex there runs the chat's action. */
    private suspend fun verify(sessionId: String, blockId: String): String? {
        repeat(VERIFY_TRIES) {
            try {
                // Probe an empty page. Reading real history can itself fail on an old helper.
                val reply = connection.readTranscript(sessionId, blockId, before = 0L)
                if (installed(reply, blockId)) return null
            } catch (_: RexError) {
                // An action error during reload is not evidence that the update succeeded.
            }
            delay(VERIFY_GAP_MS)
        }
        return "Compy saved compy.lua, but Rex there didn't load it. Run rex config reload on that computer."
    }

    private fun ids(sessionId: String, block: String, extra: JsonObjectBuilder.() -> Unit = {}) = buildJsonObject {
        put("session_id", sessionId)
        put("block_id", block)
        extra()
    }

    companion object {
        private const val TERMINAL = "com.superlogical.terminal"
        private const val POLL_MS = 300L
        private const val TOTAL_MS = 45_000L
        internal fun installed(reply: JsonObject?, blockId: String): Boolean =
            reply != null && reply["block_id"].str() == blockId &&
                (reply["version"].int() ?: 0) >= TranscriptFeed.COMPY_LUA_VERSION

        private const val VERIFY_TRIES = 8
        private const val VERIFY_GAP_MS = 500L
        private const val MAX_OUTPUT = 8_000
        private val WINDOWS_PATH = Regex("""^([A-Za-z]:[\\/]|\\\\)""")

        /** What a step of the script failing means, for people. */
        internal fun failureMessage(step: InstallStep?, detail: String?): String = when (step) {
            InstallStep.Home -> "That computer's account has no home folder set."
            InstallStep.Folder -> "Couldn't make ~/.config/rex on that computer."
            InstallStep.Write -> "Couldn't save compy.lua in ~/.config/rex on that computer."
            InstallStep.Config -> "Couldn't add the line to Rex's config on that computer."
            InstallStep.Reload -> "Compy saved compy.lua, but Rex there couldn't reload its config. Run rex config reload on that computer."
            null -> "The setup failed on that computer."
        } + detail(detail)

        private fun detail(text: String?) = if (text.isNullOrBlank()) "" else "\n$text"

        /** The last thing the terminal said before the script's own last line, which tells why. */
        internal fun lastWords(output: String): String? = output.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("compy-setup:") }
            .lastOrNull()
            ?.take(160)
    }
}
