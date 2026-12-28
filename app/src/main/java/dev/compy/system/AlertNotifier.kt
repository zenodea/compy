package dev.compy.system

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import dev.compy.AppState
import dev.compy.CompyApp
import dev.compy.MainActivity
import dev.compy.R
import dev.compy.rex.ProgramStatus
import dev.compy.rex.RexError
import dev.compy.rex.ServerConnection
import dev.compy.rex.replyIdentity
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

object AlertChannels {
    const val WATCHING = "watching"
    const val NEEDS_YOU = "needs_you"
    const val FINISHED = "finished"
    const val ERRORS = "errors"

    fun create(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        fun channel(id: String, name: String, description: String, importance: Int) =
            NotificationChannel(id, name, importance).also { it.description = description }
        manager.createNotificationChannels(
            listOf(
                channel(NEEDS_YOU, "Agent needs you", "A program is waiting for your permission, answer or password", NotificationManager.IMPORTANCE_HIGH),
                channel(FINISHED, "Agent finished", "A program reports that it's done", NotificationManager.IMPORTANCE_DEFAULT),
                channel(ERRORS, "Errors", "A program reports that it failed", NotificationManager.IMPORTANCE_DEFAULT),
                channel(WATCHING, "Background connection", "The ongoing notification Android requires while Compy stays connected", NotificationManager.IMPORTANCE_MIN),
            ),
        )
    }
}

/** What, if anything, a status change should alert about. */
internal enum class AlertKind { NeedsYou, Finished, Failed }

internal fun alertKind(status: ProgramStatus?): AlertKind? = when {
    status == null -> null
    status.isBlocked -> AlertKind.NeedsYou
    status.isError -> AlertKind.Failed
    status.isDone -> AlertKind.Finished
    else -> null
}

/**
 * Whether a report should alert. A finished report found on reconnecting is only worth mentioning
 * if it's recent, while something still waiting on you always is.
 */
internal fun shouldAlert(previous: ProgramStatus?, status: ProgramStatus, now: Instant): Boolean {
    val kind = alertKind(status) ?: return false
    if (kind != AlertKind.Finished || previous?.isWorking == true) return true
    val at = status.updatedAt?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: return false
    return at.isAfter(now.minusSeconds(FINISHED_RECENT_SECONDS))
}

private const val FINISHED_RECENT_SECONDS = 600L
private const val RETRY_LIFETIME_MS = 5 * 60_000L

/** A reply may be a password. Keep it out of notification extras, history and persistent storage. */
internal class UnsentReplies(private val elapsedMs: () -> Long) {
    private class Draft(val token: String, val text: String, val savedAt: Long)
    private val drafts = ConcurrentHashMap<String, Draft>()

    fun save(block: String, text: String): String {
        val token = UUID.randomUUID().toString()
        drafts[block] = Draft(token, text, elapsedMs())
        return token
    }

    fun take(block: String, token: String): String? {
        val draft = drafts[block] ?: return null
        if (draft.token != token || !drafts.remove(block, draft)) return null
        // The cleanup coroutine may not have run yet, especially just after the phone woke up.
        return draft.text.takeIf { elapsedMs() - draft.savedAt < RETRY_LIFETIME_MS }
    }

    fun clear(block: String) { drafts.remove(block) }
}

/** Turns program status changes into notifications, and clears them when no longer relevant. */
class AlertNotifier(private val context: Context, private val app: AppState) {
    private val seen = context.getSharedPreferences("alerts", Context.MODE_PRIVATE)
    private val manager = NotificationManagerCompat.from(context)
    internal val replies = UnsentReplies(SystemClock::elapsedRealtime)

    suspend fun watch(connection: ServerConnection) {
        AlertChannels.create(context)
        var previous = emptyMap<String, ProgramStatus>()
        connection.statuses.collect { now ->
            for ((block, status) in now) {
                val before = previous[block]
                if (before == status) continue
                handle(connection, block, before, status)
            }
            // Status that's gone means the program moved on.
            (previous.keys - now.keys).forEach { block ->
                cancel(block)
                // Otherwise the record of what was last alerted grows by one for every pane ever seen.
                seen.edit().remove(block).apply()
            }
            previous = now
        }
    }

    private fun handle(connection: ServerConnection, block: String, before: ProgramStatus?, status: ProgramStatus) {
        if (alertKind(status) == null) {
            if (seen.contains(block)) seen.edit().remove(block).apply()
            cancel(block)
            return
        }
        // The saved key only deduplicates alerts. It can't tell us what the pane is running now.
        val report = status.replyIdentity()
        val key = report ?: "${status.state}|${status.updatedAt}"
        if (seen.getString(block, null) == key) return
        replies.clear(block)
        seen.edit().putString(block, key).apply()
        // After it is recorded as seen, so unmuting a window doesn't bring up what it missed.
        if (!shouldAlert(before, status, Instant.now()) || isOnScreen(connection, block) || app.isMuted(connection, block)) return
        post(connection, block, status, report)
    }

    private fun isOnScreen(connection: ServerConnection, block: String): Boolean {
        if (!app.foreground.value || !app.workspaceShown) return false
        val selected = app.selection.value ?: return false
        if (selected.serverId != connection.config.id) return false
        return connection.views.value[selected.sessionId]?.activeWindow?.shownBlocks?.any { it.id == block } == true
    }

    private fun post(connection: ServerConnection, block: String, status: ProgramStatus, report: String?) {
        // A detached pane isn't in any window, but its program can still need attention.
        val view = connection.views.value.values.firstOrNull { v ->
            v.windowOf(block) != null || connection.detached.value[v.sessionId]?.any { it.id == block } == true
        } ?: return
        val window = view.windowOf(block)
        val who = status.app?.replaceFirstChar { it.uppercase() } ?: "A program"
        val kind = alertKind(status) ?: return
        val (channel, title) = when (kind) {
            AlertKind.NeedsYou -> AlertChannels.NEEDS_YOU to "$who ${status.blockedReason}"
            AlertKind.Finished -> AlertChannels.FINISHED to "$who finished"
            AlertKind.Failed -> AlertChannels.ERRORS to "$who hit an error"
        }
        val body = status.message ?: window?.displayTitle(connection.titles.value) ?: connection.titles.value[block] ?: "Detached pane"
        val where = "${view.label} · ${connection.label.value}"
        postNotification(block, channel, title, body, where, connection.config.id, view.sessionId, kind == AlertKind.NeedsYou, report)
    }

    private fun postNotification(
        block: String,
        channel: String,
        title: String,
        body: String,
        where: String,
        serverId: String,
        sessionId: String,
        urgent: Boolean,
        report: String?,
        retry: String? = null,
    ) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val request = block.hashCode()
        val open = PendingIntent.getActivity(
            context, request,
            Intent(context, MainActivity::class.java)
                .setAction("open-$block")
                .putExtra(MainActivity.EXTRA_SERVER, serverId)
                .putExtra(MainActivity.EXTRA_SESSION, sessionId)
                .putExtra(MainActivity.EXTRA_BLOCK, block),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val target = Intent(context, AlertReplyReceiver::class.java)
            .putExtra(MainActivity.EXTRA_SERVER, serverId)
            .putExtra(MainActivity.EXTRA_SESSION, sessionId)
            .putExtra(MainActivity.EXTRA_BLOCK, block)
            .putExtra(EXTRA_QUESTION, body)
            .putExtra(EXTRA_WHERE, where)
            .putExtra(EXTRA_REPORT, report)
        val reply = report?.let {
            val replyIntent = PendingIntent.getBroadcast(
                context, request, target.setAction("reply-$serverId-$block-$report"),
                // Inline replies have to fill in the intent, so this one must stay mutable.
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            NotificationCompat.Action.Builder(0, "Reply", replyIntent)
                .addRemoteInput(RemoteInput.Builder(AlertReplyReceiver.KEY_TEXT).setLabel("Reply to this pane").build())
                .setAllowGeneratedReplies(false)
                // A reply types into a terminal, so it must never work from a locked phone.
                .setAuthenticationRequired(true)
                .build()
        }
        val accent = app.notificationAccent.value
        val notification = NotificationCompat.Builder(context, channel)
            .setColor(accent)
            .setSmallIcon(R.drawable.ic_tile)
            .setContentTitle(title)
            .setContentText(body)
            .setSubText(where)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(open)
            .setAutoCancel(true)
            .apply {
                if (reply != null && retry != null) {
                    val resend = PendingIntent.getBroadcast(
                        context, request, target.setAction("retry-$retry").putExtra(EXTRA_RETRY, retry),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT,
                    )
                    addAction(NotificationCompat.Action.Builder(0, "Retry reply", resend).setAuthenticationRequired(true).build())
                }
                if (reply != null) addAction(reply)
            }
            .setCategory(if (urgent) NotificationCompat.CATEGORY_REMINDER else NotificationCompat.CATEGORY_STATUS)
            .setPriority(if (urgent) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            // Terminal text can be sensitive, so hide the details on the lock screen.
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                NotificationCompat.Builder(context, channel)
                    .setColor(accent)
                    .setSmallIcon(R.drawable.ic_tile)
                    .setContentTitle("Compy")
                    .setContentText("A program needs attention")
                    .build(),
            )
            .build()
        runCatching { manager.notify(block, NOTIFICATION_ID, notification) }
    }

    fun cancel(block: String) {
        replies.clear(block)
        manager.cancel(block, NOTIFICATION_ID)
    }

    /**
     * Confirms a reply. Android keeps showing a notification that was replied to, with a spinner,
     * until the app posts it again, so cancelling alone leaves it stuck. This replaces it quietly
     * and lets it time out by itself.
     */
    fun replySent(block: String) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val notification = NotificationCompat.Builder(context, AlertChannels.FINISHED)
            .setColor(app.notificationAccent.value)
            .setSmallIcon(R.drawable.ic_tile)
            // Without the text: it may be a password, and this sits in the shade for a few seconds.
            .setContentTitle("Reply sent")
            .setSilent(true)
            .setAutoCancel(true)
            .setTimeoutAfter(REPLY_CONFIRM_MS)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .build()
        runCatching { manager.notify(block, NOTIFICATION_ID, notification) }
    }

    fun isCurrent(block: String, intent: Intent): Boolean =
        intent.getStringExtra(EXTRA_REPORT)?.let { it == seen.getString(block, null) } == true

    /** Only offer a retry when no paste may have reached the pane. */
    fun replyFailed(block: String, serverId: String, sessionId: String, intent: Intent, title: String, unsent: String?, allowReply: Boolean = true) {
        if (!isCurrent(block, intent)) return
        val retry = unsent?.let { replies.save(block, it) }
        if (retry != null) app.scope.launch {
            delay(RETRY_LIFETIME_MS)
            replies.take(block, retry)
        }
        postNotification(
            block, AlertChannels.NEEDS_YOU, title,
            intent.getStringExtra(EXTRA_QUESTION) ?: "Tap to open the pane",
            intent.getStringExtra(EXTRA_WHERE).orEmpty(), serverId, sessionId, urgent = false,
            report = if (allowReply) intent.getStringExtra(EXTRA_REPORT) else null, retry = retry,
        )
    }

    private companion object {
        const val NOTIFICATION_ID = 2
        const val REPLY_CONFIRM_MS = 3_000L
    }
}

private const val EXTRA_RETRY = "retry"
private const val EXTRA_REPORT = "report"
private const val EXTRA_QUESTION = "question"
private const val EXTRA_WHERE = "where"

/** Sends text typed into a notification to its pane. */
class AlertReplyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val server = intent.getStringExtra(MainActivity.EXTRA_SERVER) ?: return
        val session = intent.getStringExtra(MainActivity.EXTRA_SESSION) ?: return
        val block = intent.getStringExtra(MainActivity.EXTRA_BLOCK) ?: return
        val report = intent.getStringExtra(EXTRA_REPORT) ?: return
        val app = (context.applicationContext as CompyApp).state
        val notifier = app.notifier
        if (!notifier.isCurrent(block, intent)) return
        val retry = intent.getStringExtra(EXTRA_RETRY)
        val text = if (retry == null) {
            RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_TEXT)?.toString()
        } else notifier.replies.take(block, retry)
        if (text.isNullOrEmpty()) {
            if (retry != null) notifier.replyFailed(block, server, session, intent, "Reply expired. Please type it again.", null)
            return
        }
        notifier.replies.clear(block)
        val pending = goAsync()
        app.scope.launch {
            var pasting = false
            try {
                // A cold process may still be loading saved servers. The entire broadcast has about ten seconds.
                withTimeoutOrNull(REPLY_DEADLINE_MS) {
                    val connection = app.connections.first { server in it }.getValue(server)
                    connection.sendNotificationReply(session, block, text, report) {
                        check(notifier.isCurrent(block, intent))
                        pasting = true
                    }
                } ?: error("Reply timed out")
                if (notifier.isCurrent(block, intent)) notifier.replySent(block)
            } catch (e: Exception) {
                val uncertain = pasting && (e !is RexError || e.code == "unconfirmed")
                val stale = e is RexError && (e.code == "stale_reply" || e.code == "not_found")
                val title = when {
                    stale -> "Question no longer current. Open the pane."
                    uncertain -> "Reply not confirmed. Check the pane."
                    e is RexError && e.code == "sending" -> "Already sending a message to this pane"
                    else -> "Reply not sent. Retry within 5 minutes."
                }
                val safeToRetry = !stale && !uncertain
                notifier.replyFailed(block, server, session, intent, title, text.takeIf { safeToRetry }, allowReply = safeToRetry)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val KEY_TEXT = "reply"
        private const val REPLY_DEADLINE_MS = 8_000L
    }
}
