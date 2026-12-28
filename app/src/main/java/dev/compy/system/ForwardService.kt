package dev.compy.system

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import dev.compy.AppState
import dev.compy.CompyApp
import dev.compy.MainActivity
import dev.compy.R
import dev.compy.rex.ForwardInfo
import dev.compy.ui.forwardSummary
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Runs while any port is forwarded to this phone. Once the browser is in front, Android freezes
 * an app in the background within a minute or so, and a frozen app accepts no connections, so the
 * page would stop loading. A foreground service is what keeps it running, and its notification
 * says which ports this phone is listening on, with a way to stop them.
 */
class ForwardService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    private var following: Job? = null

    override fun onCreate() {
        super.onCreate()
        runCatching {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "Port forwards", NotificationManager.IMPORTANCE_LOW)
                    .also { it.description = "Shown while a port on a server is forwarded to this phone" },
            )
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = (application as CompyApp).state
        if (intent?.action == ACTION_STOP) {
            app.connections.value.values.forEach { it.forwards.stopAll() }
            finish()
            return START_NOT_STICKY
        }
        val started = runCatching {
            ServiceCompat.startForeground(this, ONGOING_ID, notice(emptyList()), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        }.isSuccess
        if (!started) {
            finish()
            return START_NOT_STICKY
        }
        if (following?.isActive != true) {
            following = app.scope.launch {
                combine(allForwards(app), app.notificationAccent) { list, _ -> list }.collect { list ->
                    if (list.isEmpty()) {
                        finish()
                    } else {
                        runCatching { getSystemService(NotificationManager::class.java).notify(ONGOING_ID, notice(list)) }
                    }
                }
            }
        }
        // Forwards don't survive the app's process, so there is nothing to come back for.
        return START_NOT_STICKY
    }

    private fun finish() {
        following?.cancel()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        following?.cancel()
        super.onDestroy()
    }

    private fun notice(forwards: List<ForwardInfo>): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 2, Intent(this, ForwardService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val where = forwards.distinctBy { it.localPort }.joinToString(", ") { it.localAddress }
        return NotificationCompat.Builder(this, CHANNEL)
            .setColor((application as CompyApp).state.notificationAccent.value)
            .setSmallIcon(R.drawable.ic_tile)
            .setContentTitle(forwardSummary(forwards) ?: "Forwarding ports")
            .setContentText(if (where.isEmpty()) null else "Open $where in a browser on this phone")
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(0, "Stop forwarding", stop)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        private const val ONGOING_ID = 3
        private const val CHANNEL = "forwards"
        private const val ACTION_STOP = "dev.compy.action.STOP_FORWARDING"

        @OptIn(ExperimentalCoroutinesApi::class)
        private fun allForwards(app: AppState): Flow<List<ForwardInfo>> = app.connections.flatMapLatest { map ->
            val flows = map.values.map { it.forwards.forwards }
            if (flows.isEmpty()) flowOf(emptyList()) else combine(flows) { lists -> lists.flatMap { it } }
        }

        /**
         * Starts the service when the first port is forwarded. That only happens when someone
         * asks for it in the app, which is on screen then, as Android requires.
         */
        fun follow(context: Context, app: AppState) {
            app.scope.launch {
                allForwards(app).map { it.isNotEmpty() }.distinctUntilChanged().collect { any ->
                    if (any) runCatching { context.startForegroundService(Intent(context, ForwardService::class.java)) }
                }
            }
        }
    }
}
