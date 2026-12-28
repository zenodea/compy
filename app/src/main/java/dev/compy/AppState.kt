package dev.compy

import androidx.compose.ui.graphics.toArgb
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.SystemClock
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import dev.compy.data.HostIcon
import dev.compy.data.SavedServer
import dev.compy.data.moved
import dev.compy.data.SavedTheme
import dev.compy.data.Settings
import dev.compy.data.SettingsStore
import dev.compy.rex.ConnectionState
import dev.compy.rex.files.FetchProgress
import dev.compy.rex.files.keptText
import dev.compy.rex.files.summary
import dev.compy.system.DownloadsSink
import dev.compy.rex.ServerConfig
import dev.compy.rex.SshAddress
import dev.compy.rex.SshHostKey
import dev.compy.rex.SshTunnel
import dev.compy.system.SshKeys
import java.util.concurrent.ConcurrentHashMap
import dev.compy.system.AlertNotifier
import dev.compy.system.AppIcons
import dev.compy.system.Shortcuts
import dev.compy.system.StatusPublisher
import dev.compy.system.WatchService
import dev.compy.rex.ServerConnection
import dev.compy.rex.stream.TerminalColors
import dev.compy.term.TerminalFonts
import dev.compy.term.terminalThemeId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

/** What the workspace is showing. */
data class Selection(val serverId: String, val sessionId: String)

/** App-wide state: saved servers, live connections and the current selection. */
class AppState(private val context: Context) : DefaultLifecycleObserver {
    val store = SettingsStore(context)
    // Work started here has no one above it to catch what it throws, and an uncaught exception
    // ends the whole app. One failed save or widget update is logged and the app carries on.
    val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default +
            kotlinx.coroutines.CoroutineExceptionHandler { _, e -> android.util.Log.e("Compy", "Background work failed", e) },
    )

    private val http = OkHttpClient.Builder()
        // Rex's server pings every 120 seconds. Pinging on the same schedule notices a dead server.
        .pingInterval(120, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .connectTimeout(10, TimeUnit.SECONDS)
        .build()

    val settings: StateFlow<Settings> = store.settings.stateIn(
        scope, SharingStarted.Eagerly, runBlocking { store.settings.first() },
    )
    val servers: StateFlow<List<SavedServer>> = store.servers.stateIn(
        scope, SharingStarted.Eagerly, runBlocking { store.servers.first() },
    )

    private val _connections = MutableStateFlow<Map<String, ServerConnection>>(emptyMap())
    val connections: StateFlow<Map<String, ServerConnection>> = _connections.asStateFlow()

    private val hostThemeRevision = MutableStateFlow(0)

    private val _selection = MutableStateFlow(
        settings.value.let { s ->
            val server = s.lastServerId
            val session = s.lastSessionId
            if (server != null && session != null) Selection(server, session) else null
        },
    )
    val selection: StateFlow<Selection?> = _selection.asStateFlow()
    internal val unreadWindows = UnreadWindows()
    @Volatile internal var workspaceShown = false

    // Only the latest tap should take effect when Rex reconnects.
    internal class FocusRequest(val selection: Selection, val windowId: String?, val blockId: String?)
    internal val pendingFocus = MutableStateFlow<FocusRequest?>(null)

    private val _foreground = MutableStateFlow(false)
    val foreground: StateFlow<Boolean> = _foreground.asStateFlow()

    private val _locked = MutableStateFlow(true)
    val locked: StateFlow<Boolean> = _locked.asStateFlow()

    private val _fonts = MutableStateFlow(TerminalFonts.bundled(context))
    val fonts: StateFlow<TerminalFonts> = _fonts.asStateFlow()

    /** Fires when something outside the sidebar, such as a shortcut, opens a session. */
    private val _openRequests = MutableSharedFlow<Selection>(replay = 1, extraBufferCapacity = 1)
    val openRequests: SharedFlow<Selection> = _openRequests.asSharedFlow()

    /** A session whose detached panes should be listed the next time it's on screen. */
    private val _detachedRequest = MutableStateFlow<String?>(null)
    val detachedRequest: StateFlow<String?> = _detachedRequest.asStateFlow()

    /** Whether the phone is in dark mode, which picks the terminal theme when there is one for each. */
    val systemDark: StateFlow<Boolean> = dev.compy.term.systemDarkMode(context)

    /** Colors for the app's own interface, or null to use wallpaper colors. */
    val appColors: StateFlow<TerminalColors?> = combine(settings, selection, hostThemeRevision, systemDark) { s, sel, _, dark ->
        if (s.appColors != "host") return@combine null
        when (s.terminalThemeId(dark)) {
            "rex" -> {
                val serverId = sel?.serverId ?: _connections.value.keys.firstOrNull()
                // A host that sets no colors leaves its terminals in the engine's own, white on
                // black, and the app around them takes those rather than unrelated wallpaper ones.
                _connections.value[serverId]?.hostTheme?.value ?: serverId?.let { s.hostThemes[it]?.toColors() }
                    ?: dev.compy.term.Themes.ENGINE_DEFAULT
            }
            "material" -> null
            else -> dev.compy.ui.common.TerminalThemes.fixedColors(s, dark)
        }
    }.stateIn(scope, SharingStarted.Eagerly, null)

    internal val notificationAccent = combine(settings, appColors, systemDark) { s, host, dark ->
        dev.compy.ui.common.appScheme(context, s, host, dark).primary.toArgb()
    }.stateIn(scope, SharingStarted.Eagerly, android.app.Notification.COLOR_DEFAULT)

    val notifier = AlertNotifier(context, this)
    internal val drafts = PaneDrafts()

    /** Panes kept on the phone to read without a connection. */
    val saved = dev.compy.data.SavedPaneStore(java.io.File(context.filesDir, "saved")).also { store ->
        scope.launch(Dispatchers.IO) { store.load() }
    }

    private var pauseJob: Job? = null
    private var leftAt = 0L

    // These are above the block that follows, which starts reading the saved servers on another
    // thread at once. Declared below it, they were not there yet when that thread asked for them.

    /** Compy's own SSH key, which SSH hosts are given the public half of. */
    val sshKeys = SshKeys(context)

    /** The SSH connection each SSH host's server is reached through, by server. */
    private val tunnels = ConcurrentHashMap<String, SshTunnel>()

    /** Host keys trusted a moment ago, which saving hasn't caught up with yet. */
    private val trustedNow = ConcurrentHashMap<String, SshHostKey>()

    init {
        scope.launch { servers.collect(::syncConnections) }
        // React when alerts are switched on or off, or the first server is added.
        scope.launch {
            settings.map { it.backgroundAlerts }.distinctUntilChanged().drop(1).collect { if (_foreground.value) syncService() }
        }
        scope.launch { servers.map { it.isNotEmpty() }.distinctUntilChanged().drop(1).collect { if (_foreground.value) syncService() } }
        scope.launch {
            // Only when the font changes: any other setting saved, such as the session last opened,
            // would read the font file again and make every terminal measure itself.
            settings.map { it.customFontPath }.distinctUntilChanged().collect { path ->
                _fonts.value = path?.let { TerminalFonts.fromFile(context, File(it)) } ?: TerminalFonts.bundled(context)
            }
        }
        ProcessLifecycleOwner.get().lifecycle.addObserver(this)
        StatusPublisher(context, this).start()
        dev.compy.system.ForwardService.follow(context, this)
        scope.launch {
            connections.collectLatest { map ->
                coroutineScope {
                    map.values.forEach { c ->
                        settings.value.hostThemes[c.config.id]?.let { c.seedHostTheme(it.toColors()) }
                        hostThemeRevision.update { it + 1 }
                        launch { watchHost(c) }
                    }
                }
            }
        }
        scope.launch {
            connections.collectLatest { map ->
                coroutineScope {
                    map.values.forEach { c ->
                        launch {
                            c.clipboard.collect { text ->
                                if (_foreground.value) {
                                    runCatching {
                                        context.getSystemService(ClipboardManager::class.java)
                                            .setPrimaryClip(ClipData.newPlainText("Terminal", text))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        context.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    scope.launch(Dispatchers.Main) {
                        if (_foreground.value || watching) _connections.value.values.forEach { it.retryNow() }
                    }
                }
            },
        )
    }

    /** The SSH connection behind a server, or null for one reached directly. */
    fun sshTunnel(serverId: String): SshTunnel? = tunnels[serverId]

    /** Accepts the key an SSH host showed, and tries the host again. */
    fun trustSshHost(serverId: String) {
        val tunnel = tunnels[serverId] ?: return
        val shown = tunnel.untrusted.value?.key ?: return
        trustedNow[tunnel.address.knownAs] = shown
        updateSettings { it.copy(sshHostKeys = it.sshHostKeys + (tunnel.address.knownAs to shown.saved)) }
        tunnel.close()
        _connections.value[serverId]?.retryNow()
    }

    private suspend fun syncConnections(saved: List<SavedServer>) {
        val current = _connections.value
        val next = saved.associate { s ->
            val existing = current[s.id]
            s.id to if (existing != null && existing.config.url == s.url) {
                // Only a new address needs a new connection.
                existing.also { it.rename(s.label, s.icon) }
            } else {
                existing?.shutdown()
                tunnels.remove(s.id)?.close()
                val tunnel = SshAddress.parse(s.url)?.takeIf { SshAddress.isSsh(s.url) }?.let { address ->
                    SshTunnel(
                        address,
                        identity = { sshKeys.pair() },
                        trusted = { trustedNow[address.knownAs] ?: SshHostKey.ofSaved(settings.value.sshHostKeys[address.knownAs]) },
                    )
                }
                if (tunnel != null) tunnels[s.id] = tunnel
                ServerConnection(
                    // Behind a tunnel every request goes to a stand-in address, and the tunnel's sockets carry it.
                    ServerConfig(s.id, s.url, if (tunnel != null) SshTunnel.BASE_URL else s.url), s.label,
                    tunnel?.let { http.newBuilder().socketFactory(it.socketFactory).build() } ?: http, scope,
                    clientLabel = Build.MODEL ?: "Android",
                    clientVersion = BuildConfigVersion,
                    icon = s.icon,
                ).also {
                    it.acceptsClipboard = { _foreground.value }
                    val self = it
                    it.isMuted = { block -> isMuted(self, block) }
                }
            }
        }
        current.filterKeys { it !in next }.forEach { (id, connection) ->
            connection.shutdown()
            tunnels.remove(id)?.close()
        }
        // A foreground or service start between checking visibility and publishing the map
        // would skip these connections and leave them paused until the next app switch.
        withContext(Dispatchers.Main) {
            for ((id, connection) in next) {
                if (current[id] === connection) continue
                if (!_foreground.value) connection.pauseStreams()
                if (_foreground.value || watching) connection.connect()
            }
            _connections.value = InOrder(next)
        }
    }

    private suspend fun watchHost(c: ServerConnection) = coroutineScope {
        launch {
            c.hostTheme.filterNotNull().collect { colors ->
                hostThemeRevision.update { it + 1 }
                val saved = colors.toSaved()
                if (settings.value.hostThemes[c.config.id] != saved) {
                    updateSettings { it.copy(hostThemes = it.hostThemes + (c.config.id to saved)) }
                }
            }
        }
        // A host we've never seen needs one terminal opened to learn its colors.
        launch { c.selections.collect { requestOpen(Selection(c.config.id, it)) } }
        launch { notifier.watch(c) }
        launch { c.views.collect { if (it.isNotEmpty() && c.config.id !in settings.value.hostThemes) c.learnHostTheme() } }
    }

    private fun SavedTheme.toColors() = TerminalColors(
        foreground, background, cursor,
        TerminalColors.BUILTIN_PALETTE.copyOf().also { p -> ansi.forEachIndexed { i, v -> if (i < 16) p[i] = v } },
        scheme,
    )

    private fun TerminalColors.toSaved() = SavedTheme(
        foreground, background, cursor,
        (palette ?: TerminalColors.BUILTIN_PALETTE).take(16),
        scheme,
    )

    /** True while the background service keeps connections open with the app closed. */
    @Volatile var watching = false
        private set

    /** Called by the background service when it starts and stops. */
    fun setWatching(active: Boolean) {
        watching = active
        if (active) {
            _connections.value.values.forEach { it.connect() }
        } else if (!_foreground.value) {
            // Stopped from its notification with the app closed: nothing is left to keep these open for.
            _connections.value.values.forEach { it.pause() }
        }
    }

    /** Opens a specific pane, such as from a notification, once its server is connected. */
    fun openBlock(serverId: String, sessionId: String, blockId: String) {
        requestOpen(Selection(serverId, sessionId), blockId = blockId)
    }

    /** Shows a pane in the open session, however it's currently tucked away. */
    internal suspend fun revealPane(connection: ServerConnection, sessionId: String, blockId: String) {
        try {
            withTimeoutOrNull(OPEN_TIMEOUT_MS) {
                if (connection.revealBlock(sessionId, blockId)) {
                    // Don't count the old window as visited while its replacement is on the way.
                    connection.views.first { it[sessionId]?.activeWindow?.layerOf(blockId) != null }
                } else {
                    showDetached(sessionId)
                }
            }
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            if (connection.state.value == ConnectionState.Connected) notice(e.message ?: "Couldn't open this pane")
        }
    }

    /** Whether the tab holding a pane is muted, so the pane raises no attention mark, alert or notification. */
    fun isMuted(connection: ServerConnection, blockId: String): Boolean {
        val muted = settings.value.mutedTabs
        if (muted.isEmpty()) return false
        val window = connection.views.value.values.firstNotNullOfOrNull { it.windowOf(blockId) } ?: return false
        return window.id in muted
    }

    fun setTabMuted(connection: ServerConnection, window: dev.compy.rex.WindowView, muted: Boolean) {
        updateSettings { it.copy(mutedTabs = if (muted) it.mutedTabs + window.id else it.mutedTabs - window.id) }
        // Marks already raised would otherwise stay until each pane is looked at.
        if (muted) window.blocks.forEach { connection.clearAttention(it.id) }
    }

    fun showDetached(sessionId: String?) {
        _detachedRequest.value = sessionId
    }

    private fun syncService() {
        if (settings.value.backgroundAlerts && servers.value.isNotEmpty()) {
            WatchService.start(context)
        } else {
            WatchService.stop(context)
        }
    }

    fun select(selection: Selection?, windowId: String? = null, blockId: String? = null) {
        pendingFocus.value = if (selection != null && (windowId != null || blockId != null)) {
            FocusRequest(selection, windowId, blockId)
        } else null
        _selection.value = selection
        updateSettings { it.copy(lastServerId = selection?.serverId, lastSessionId = selection?.sessionId) }
    }

    fun requestOpen(selection: Selection, windowId: String? = null, blockId: String? = null) {
        select(selection, windowId, blockId)
        _openRequests.tryEmit(selection)
    }

    /** Forgets the last request, which is kept for a screen that wasn't there yet to receive it. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun openRequestHandled() = _openRequests.resetReplayCache()

    /** Keeps the launcher's long-press menu pointing at recently used windows. */
    fun recordRecent(serverId: String, sessionId: String, title: String) {
        Shortcuts.publish(context, serverId, sessionId, title)
    }

    fun unlock() {
        _locked.value = false
    }

    fun addServer(label: String, url: String): String {
        val id = UUID.randomUUID().toString()
        scope.launch { store.updateServers { it + SavedServer(id, label, url) } }
        return id
    }

    fun removeServer(id: String) {
        drafts.forgetServer(id)
        // Through select, so the next launch doesn't reopen a session on a server that's gone.
        if (_selection.value?.serverId == id) select(null)
        // Its host's key is forgotten with it, unless another server is on the same host, so a
        // host whose key changed for good reason can be added again and trusted afresh.
        val host = tunnels[id]?.address?.knownAs?.takeIf { known -> tunnels.none { (other, t) -> other != id && t.address.knownAs == known } }
        if (host != null) trustedNow.remove(host)
        updateSettings { it.copy(hostThemes = it.hostThemes - id, sshHostKeys = if (host != null) it.sshHostKeys - host else it.sshHostKeys) }
        scope.launch { store.updateServers { list -> list.filterNot { it.id == id } } }
    }

    fun renameServer(id: String, label: String, icon: HostIcon) {
        scope.launch { store.updateServers { list -> list.map { if (it.id == id) it.copy(label = label, icon = icon.saved) else it } } }
    }

    /** Moves a server a place up or down the list, which is the order every screen shows them in. */
    fun moveServer(id: String, down: Boolean) {
        scope.launch { store.updateServers { list -> list.moved(list.indexOfFirst { it.id == id }, down) } }
    }

    fun updateSettings(change: (Settings) -> Settings) {
        scope.launch { store.updateSettings(change) }
    }

    /** Things to tell the person whichever screen is up, such as how a download ended. */
    private val _notices = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val notices: SharedFlow<String> = _notices.asSharedFlow()

    fun notice(text: String) {
        _notices.tryEmit(text)
    }

    /** The download under way, or null. One at a time, which keeps its progress to one line. */
    private val _download = MutableStateFlow<FetchProgress?>(null)
    val download: StateFlow<FetchProgress?> = _download.asStateFlow()
    private var downloadJob: Job? = null

    /**
     * Saves a file, or a folder and everything in it, from a pane's machine to the phone's
     * Downloads. It runs here and not with a screen, so it carries on while other things are
     * looked at, and says how it ended as a notice.
     */
    fun download(connection: ServerConnection, sessionId: String, blockId: String, path: String) {
        if (downloadJob?.isActive == true) return notice("A download is already running")
        _download.value = FetchProgress(path.trimEnd('/').substringAfterLast('/').ifEmpty { path }, folder = false, files = 0, skipped = 0, bytes = 0, total = -1)
        downloadJob = scope.launch(Dispatchers.IO) {
            try {
                val fetched = connection.fetch(sessionId, blockId, path, DownloadsSink(context)) { _download.value = it }
                notice(fetched.summary())
            } catch (e: CancellationException) {
                // What came whole stays, which is worth saying when it's half a folder.
                notice("Download stopped" + _download.value.keptText())
                throw e
            } catch (e: Exception) {
                val why = e.message?.takeIf { it.isNotBlank() } ?: "Couldn't download that"
                notice(if (e is dev.compy.rex.RexError && e.code == "no_room") why else why.trimEnd('.') + _download.value.keptText())
            } finally {
                _download.value = null
            }
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
    }

    /**
     * Choices made since the app started about showing an agent pane as a chat. They are saved
     * too, but saving takes a moment, and the button should answer the tap at once. Kept here
     * and not with a screen, so the choice outlives the screen being built again, as it is when
     * a foldable opens or closes.
     */
    private val chatChoices = androidx.compose.runtime.mutableStateMapOf<String, Boolean>()

    /** Whether a pane was last seen as a chat. Reads [settings], so pass the value a screen collected. */
    fun chatShown(blockId: String, saved: Settings): Boolean = chatChoices[blockId] ?: (blockId in saved.chatPanes)

    /** Remembers whether a pane shows its chat or its terminal, for next time and across restarts. */
    fun setChatShown(blockId: String, shown: Boolean) {
        chatChoices[blockId] = shown
        updateSettings { s ->
            val panes = if (shown) (s.chatPanes - blockId) + blockId else s.chatPanes - blockId
            // The newest couple of hundred, since panes come and go.
            s.copy(chatPanes = if (panes.size > MAX_CHAT_PANES) panes.drop(panes.size - MAX_CHAT_PANES).toSet() else panes)
        }
    }

    override fun onStart(owner: LifecycleOwner) {
        _foreground.value = true
        pauseJob?.cancel()
        val away = SystemClock.elapsedRealtime() - leftAt
        // Only with the lock on. Otherwise this stays set, and turning the lock on later in
        // Settings would lock the app on the spot.
        if (settings.value.biometricLock && leftAt != 0L && away > LOCK_AFTER_MS) _locked.value = true
        _connections.value.values.forEach {
            it.retryNow()
            it.resumeStreams()
        }
        // Services can only start reliably while the app is visible, so do it here.
        syncService()
    }

    override fun onStop(owner: LifecycleOwner) {
        _foreground.value = false
        // Not the wall clock, which setting the time back would turn into never having left.
        leftAt = SystemClock.elapsedRealtime()
        AppIcons.applyChoice(context)
        // Give terminal sizes back straight away so other devices reflow, but keep the sockets for
        // a moment, because switching apps briefly is common.
        // On the main thread, where onStart cancels it. Elsewhere the cancel could arrive after
        // the wait ended, and returning at that moment left every server paused.
        pauseJob = scope.launch(Dispatchers.Main) {
            _connections.value.values.forEach { runCatching { it.releaseAllOwnership() } }
            delay(PAUSE_AFTER_MS)
            _connections.value.values.forEach { if (watching) it.pauseStreams() else it.pause() }
        }
    }

    companion object {
        private const val PAUSE_AFTER_MS = 20_000L
        private const val LOCK_AFTER_MS = 60_000L
        private const val OPEN_TIMEOUT_MS = 20_000L
        const val BuildConfigVersion = dev.compy.BuildConfig.VERSION_NAME
        private const val MAX_CHAT_PANES = 200
    }
}

/**
 * The connections in the order the servers are listed. A plain map counts as unchanged when only
 * its order changes, so moving a server up or down wouldn't show until something else changed.
 */
private class InOrder(private val map: Map<String, ServerConnection>) : Map<String, ServerConnection> by map {
    override fun equals(other: Any?): Boolean = other is InOrder && map == other.map && map.keys.toList() == other.map.keys.toList()

    override fun hashCode(): Int = map.hashCode()
}
