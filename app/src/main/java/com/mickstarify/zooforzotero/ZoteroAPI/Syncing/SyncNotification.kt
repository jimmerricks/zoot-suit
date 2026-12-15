package com.mickstarify.zooforzotero.ZoteroAPI.Syncing

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import androidx.annotation.MainThread
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.mickstarify.zooforzotero.R

private const val TAG = "SyncNotification"

/**
 * Keeps a sync going with the app away or the display off: while one runs (or edited
 * files upload), the app runs a foreground service ([SyncService]) under a notification
 * with its progress, which also holds the CPU awake.
 *
 * Without it a sync lived only as long as Android left the process alone, so the library
 * screen kept the display on: once it slept, Doze cut the network off within minutes and
 * a first sync of a large library stopped (it resumed at the next start, from its page).
 * A foreground service's process keeps its network and wake lock through Doze, and is
 * the last Android stops for memory.
 *
 * Whoever runs work [hold]s it with what the notification says, as often as that changes,
 * and [release]s it when done; the service runs while anyone holds it. The service is
 * started when the work starts, which the user's tap or the app's start sets off, so it
 * starts from the foreground, as Android 12+ requires. It stops a moment after the last
 * release ([LINGER_MS]): a queued sync follows its predecessor at once, and stopping and
 * starting between the two would need a start from the background. On Android 12+ the
 * notification of a service that ends within ten seconds isn't shown at all, so a sync
 * that finds the library up to date shows none. Without the notification permission
 * (Android 13+) the service runs all the same; only the notification isn't shown.
 *
 * Main thread only.
 */
object SyncNotification {
    private const val CHANNEL = "sync"
    const val ID = 4202
    private const val LINGER_MS = 1_000L

    /** What the notification says for one piece of work: a title, a line, how far (null: not known). */
    data class Shown(val title: String, val text: String?, val percent: Int? = null)

    // the work running, by whoever runs it, in the order it began
    private val work = LinkedHashMap<Any, Shown>()

    // the service, once it is in the foreground; null before and after
    @SuppressLint("StaticFieldLeak") // cleared in its onDestroy
    private var service: SyncService? = null
    // asked to start, not in the foreground yet
    private var starting = false

    private val main = Handler(Looper.getMainLooper())
    private val stop = Runnable {
        if (work.isNotEmpty()) return@Runnable
        service?.let {
            ServiceCompat.stopForeground(it, ServiceCompat.STOP_FOREGROUND_REMOVE)
            it.stopSelf()
        }
        // still starting: it stops itself once in the foreground (started)
    }

    /** [owner]'s work runs, and the notification says [shown]; called again as that changes. */
    @MainThread
    fun hold(context: Context, owner: Any, shown: Shown) {
        main.removeCallbacks(stop)
        val changed = work[owner] != shown
        work[owner] = shown
        when {
            service != null -> if (changed) service?.let { update(it) }
            !starting -> start(context.applicationContext)
        }
    }

    /** [owner]'s work has ended; the service stops shortly after the last. */
    @MainThread
    fun release(owner: Any) {
        if (work.remove(owner) == null) return
        if (work.isEmpty()) {
            main.postDelayed(stop, LINGER_MS)
        } else {
            service?.let { update(it) }
        }
    }

    /** The notification's words for a sync at [status]. */
    fun syncing(context: Context, status: SyncStatus): Shown {
        val title = context.getString(R.string.sync_notification_title)
        val sending = status.stages[SyncStage.EDITS]?.phase == StageState.Phase.RUNNING
        val percent = status.percent()
        return when {
            sending -> Shown(title, context.getString(R.string.sync_notification_sending))
            percent != null -> Shown(title, context.getString(R.string.sync_notification_items, percent), percent)
            else -> Shown(title, null)
        }
    }

    private fun start(context: Context) {
        try {
            ContextCompat.startForegroundService(context, Intent(context, SyncService::class.java))
            starting = true
        } catch (e: Exception) {
            // Android 12+ refuses a start from the background (a sync queued behind one
            // whose service had already stopped): the work goes on as plain work, which
            // Android may cut off; an item download resumes at the next start
            Log.w(TAG, "no foreground service for the sync: $e")
        }
    }

    /** The service is in the foreground; it stops at once if the work ended meanwhile. */
    internal fun started(service: SyncService) {
        starting = false
        this.service = service
        if (work.isEmpty()) stop.run() else update(service)
    }

    /** The service has ended (stopped, or Android's time for it ran out). */
    internal fun stopped(service: SyncService) {
        if (this.service === service) this.service = null
        starting = false
    }

    /** What the service shows as it starts. */
    internal fun notification(context: Context): android.app.Notification {
        createChannel(context)
        // the latest work is the most particular: an upload within a sync's first stage
        val shown = work.values.lastOrNull() ?: Shown(context.getString(R.string.sync_notification_title), null)
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        return NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.baseline_sync_white_24)
            .setContentTitle(shown.title)
            .setContentText(shown.text)
            .setProgress(100, shown.percent ?: 0, shown.percent == null)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(open)
            .build()
    }

    private fun update(service: SyncService) {
        try {
            NotificationManagerCompat.from(service).notify(ID, notification(service))
        } catch (e: SecurityException) {
            // no permission to show it (Android 13+): the service runs on regardless
        }
    }

    private fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.sync_channel), NotificationManager.IMPORTANCE_LOW).apply {
                description = context.getString(R.string.sync_channel_description)
            }
        )
    }
}

/**
 * The foreground service a sync runs under (see SyncNotification): it does no work of its
 * own, it only keeps the process, its network and the CPU going while the sync, which runs
 * in the app's process, isn't on screen. Started and stopped by SyncNotification.
 */
class SyncService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        // the display may go off mid-sync; a cap in case a sync never ends
        wakeLock = getSystemService(PowerManager::class.java)
            ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ZootSuit:sync")
            ?.apply { setReferenceCounted(false); acquire(WAKE_LOCK_MS) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            // at once, always: Android ends an app that was started this way and doesn't
            ServiceCompat.startForeground(
                this, SyncNotification.ID, SyncNotification.notification(this),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
            )
        } catch (e: Exception) {
            // Android 15+: data syncs' six hours a day in the foreground are used up
            Log.w(TAG, "the sync's service can't go into the foreground: $e")
            stopSelf()
            return START_NOT_STICKY
        }
        SyncNotification.started(this)
        // not restarted if Android stops it: the sync it kept going went with the process
        return START_NOT_STICKY
    }

    /** Android 15+: the time for data syncs ran out; the sync goes on as plain work. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(TAG, "the sync's service ran out of time")
        stopSelf()
    }

    override fun onDestroy() {
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
        SyncNotification.stopped(this)
        super.onDestroy()
    }

    private companion object {
        const val WAKE_LOCK_MS = 3 * 60 * 60 * 1000L
    }
}
