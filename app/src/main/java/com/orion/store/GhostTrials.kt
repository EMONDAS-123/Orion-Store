package com.orion.store

import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.net.toUri
import com.orion.store.data.Gems
import com.orion.store.data.GhostTrial
import com.orion.store.data.Settings
import com.orion.store.platform.AppTracker
import com.orion.store.platform.DhizukuBridge
import com.orion.store.ui.Store
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Ghost Trials in the background: the one-day reminder, and the end of the week. With root, Shizuku or Dhizuku the ghost is removed
 * silently; otherwise the pilot gets a notification with Remove (Android's own uninstall prompt) and Keep. Orion never removes an
 * app it didn't install as a ghost: the package must be the one recorded when the trial started.
 *
 * The job needs no network and is not persisted (Orion drops RECEIVE_BOOT_COMPLETED on purpose); it is re-armed whenever Orion
 * opens, and the store runs the same sweep on every resume, so a reboot only delays a removal until the next launch.
 */
object GhostTrials {
    private const val JOB_ID = 7341
    private const val CHANNEL = "orion_ghosts"
    const val ACTION_KEEP = "com.orion.store.GHOST_KEEP"
    const val EXTRA_APP = "appId"

    fun schedule(ctx: Context, s: Settings) {
        val js = ctx.getSystemService(JobScheduler::class.java) ?: return
        if (s.ghosts.isEmpty()) { js.cancel(JOB_ID); return }
        if (js.getPendingJob(JOB_ID) != null) return
        js.schedule(JobInfo.Builder(JOB_ID, ComponentName(ctx, GhostJob::class.java))
            .setPeriodic(3 * 60 * 60_000L, 60 * 60_000L).build())
    }

    /** What the sweep did, so the store can tell the pilot. */
    data class Outcome(val removed: List<GhostTrial> = emptyList(), val needsYou: List<GhostTrial> = emptyList())

    /**
     * One pass over every trial. [interactive]: the store is on screen and asks the pilot itself, so no notifications for ended
     * ghosts; they come back in [Outcome.needsYou].
     */
    suspend fun sweep(ctx: Context, interactive: Boolean = false): Outcome = withContext(Dispatchers.IO) {
        Store.init(ctx)
        val s = Store.settings.value
        if (s.ghosts.isEmpty()) return@withContext Outcome()
        val tracker = AppTracker(ctx).apply { root = s.rootMode }
        val now = System.currentTimeMillis()
        val removed = mutableListOf<GhostTrial>(); val needs = mutableListOf<GhostTrial>()
        // Changes per trial, merged into the live map at the end: a Keep tapped while this sweep ran is never undone
        val changed = mutableMapOf<String, GhostTrial>(); val dropped = mutableSetOf<String>()
        for ((id, t0) in s.ghosts) {
            val installed = t0.pkg.isNotBlank() && tracker.appInfo(t0.pkg).installed
            val t = Gems.activate(t0, installed, now)
            when (Gems.step(t, installed, now)) {
                Gems.Step.WAITING, Gems.Step.RUNNING -> if (t != t0) changed[id] = t
                Gems.Step.FORGET, Gems.Step.GONE -> dropped += id
                Gems.Step.REMIND -> { changed[id] = t.copy(reminded = true); notifyReminder(ctx, t, now) }
                Gems.Step.ENDED -> if (removeSilently(ctx, tracker, s, t.pkg)) {
                    dropped += id; removed += t; if (!interactive) notifyRemoved(ctx, t)
                } else if (Gems.shouldNudge(t, now)) {
                    // Asked at most once a day: in the store when it's open, by notification otherwise
                    if (interactive) needs += t else notifyEnded(ctx, t)
                    changed[id] = t.copy(nudgedAt = now)
                } else if (t != t0) changed[id] = t
            }
        }
        if (changed.isNotEmpty() || dropped.isNotEmpty()) {
            Store.settings.update { st ->
                st.copy(ghosts = st.ghosts.mapNotNull { (id, live) -> if (id in dropped) null else id to (changed[id] ?: live) }.toMap())
            }
            Store.settings.save()
        }
        schedule(ctx, Store.settings.value)
        Outcome(removed, needs)
    }

    /** Root, Shizuku or Dhizuku: remove without a prompt. False when none is ready or the removal failed. */
    suspend fun removeSilently(ctx: Context, tracker: AppTracker, s: Settings, pkg: String): Boolean {
        if (pkg.isBlank()) return false
        val dhizuku = s.useDhizuku && !s.rootMode && DhizukuBridge.granted(ctx)
        val elevated = (s.useShizuku || s.rootMode) && tracker.elevatedReady()
        if (!dhizuku && !elevated) return false
        val ok = runCatching { if (dhizuku) DhizukuBridge.uninstall(ctx, pkg) else tracker.uninstallSilent(pkg) }.isSuccess
        return ok && !tracker.appInfo(pkg).installed
    }

    /** Keep: the ghost becomes a normal app. Shared by the notification button and the store. */
    fun keep(appId: String) {
        Store.settings.update { st ->
            val t = st.ghosts[appId] ?: return@update st
            st.copy(ghosts = st.ghosts - appId, gemsKept = if (t.fromGem) (st.gemsKept + appId).distinct() else st.gemsKept)
        }
        Store.settings.save()
    }

    // region notifications

    private fun channel(ctx: Context) = NotificationManagerCompat.from(ctx).createNotificationChannel(
        NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_DEFAULT).setName(ctx.getString(R.string.ghost_channel)).build())

    private fun nid(t: GhostTrial) = ("ghost:" + t.appId).hashCode()

    private fun openApp(ctx: Context, t: GhostTrial) = PendingIntent.getActivity(ctx, nid(t),
        Intent(ctx, OrionActivity::class.java).setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP).putExtra("appId", t.appId),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun keepAction(ctx: Context, t: GhostTrial) = NotificationCompat.Action(0, ctx.getString(R.string.ghost_keep),
        PendingIntent.getBroadcast(ctx, nid(t) + 1, Intent(ctx, GhostReceiver::class.java).setAction(ACTION_KEEP).putExtra(EXTRA_APP, t.appId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))

    private fun removeAction(ctx: Context, t: GhostTrial) = NotificationCompat.Action(0, ctx.getString(R.string.ghost_remove),
        PendingIntent.getActivity(ctx, nid(t) + 2, Intent(Intent.ACTION_DELETE, "package:${t.pkg}".toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))

    private fun post(ctx: Context, t: GhostTrial, title: String, text: String, vararg actions: NotificationCompat.Action) = runCatching {
        channel(ctx)
        NotificationManagerCompat.from(ctx).notify(nid(t), NotificationCompat.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(title).setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openApp(ctx, t)).setAutoCancel(true).apply { actions.forEach { addAction(it) } }.build())
    }

    private fun notifyReminder(ctx: Context, t: GhostTrial, now: Long) = post(ctx, t,
        ctx.getString(R.string.ghost_reminder_title, t.name), ctx.getString(R.string.ghost_reminder_text, Gems.leftLabel((t.endsAt ?: now) - now)), keepAction(ctx, t))

    private fun notifyEnded(ctx: Context, t: GhostTrial) = post(ctx, t,
        ctx.getString(R.string.ghost_ended_title, t.name), ctx.getString(R.string.ghost_ended_text), removeAction(ctx, t), keepAction(ctx, t))

    private fun notifyRemoved(ctx: Context, t: GhostTrial) = post(ctx, t,
        ctx.getString(R.string.ghost_removed_title, t.name), ctx.getString(R.string.ghost_removed_text))

    fun cancel(ctx: Context, appId: String) = runCatching { NotificationManagerCompat.from(ctx).cancel(("ghost:$appId").hashCode()) }

    // endregion
}

class GhostJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    override fun onStartJob(p: JobParameters): Boolean {
        // While the store is open it sweeps on resume and asks in-app instead
        if (AutoUpdate.uiVisible) return false
        job = scope.launch { runCatching { GhostTrials.sweep(applicationContext) }; jobFinished(p, false) }
        return true
    }
    override fun onStopJob(p: JobParameters): Boolean { job?.cancel(); return true }
}

/** The Keep button on a ghost notification. */
class GhostReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        if (i.action != GhostTrials.ACTION_KEEP) return
        val id = i.getStringExtra(GhostTrials.EXTRA_APP) ?: return
        Store.init(ctx)
        GhostTrials.keep(id)
        GhostTrials.cancel(ctx, id)
        android.widget.Toast.makeText(ctx, ctx.getString(R.string.ghost_kept_toast), android.widget.Toast.LENGTH_SHORT).show()
        GhostTrials.schedule(ctx, Store.settings.value)
    }
}
