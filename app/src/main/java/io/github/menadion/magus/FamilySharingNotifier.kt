package io.github.menadion.magus

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.RemoteViews
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import com.google.firebase.auth.FirebaseAuth
import java.util.Locale

data class ActiveSharer(val uid: String, val name: String, val label: String?)

// Other family members currently sharing their location (same 15-minute live rule as the green
// map dot), folded per profile so paired phones count once and carry the active phone's label.
fun activeSharers(
    allMembers: List<Member>,
    myUid: String?,
    myPersonId: String?,
    now: Long = System.currentTimeMillis(),
): List<ActiveSharer> {
    val others = if (myUid == null) allMembers else allMembers.filter { it.uid != myUid }
    return profileMembers(others, myPersonId, now)
        .filter { it.dotState(now) == "active" }
        .sortedBy { it.name.lowercase(Locale.ROOT) }
        .map { ActiveSharer(it.uid, it.name, it.sharingLabel?.trim()?.ifBlank { null }) }
}

// Other family profiles whose sharing switch is currently on (active, waiting, or quiet).
fun switchOnProfileUids(
    allMembers: List<Member>,
    myUid: String?,
    myPersonId: String?,
    now: Long = System.currentTimeMillis(),
): Set<String> {
    val others = if (myUid == null) allMembers else allMembers.filter { it.uid != myUid }
    return profileMembers(others, myPersonId, now)
        .filter { it.sharing }
        .map { it.uid }
        .toSet()
}

fun formatSharers(sharers: List<ActiveSharer>): String =
    sharers.joinToString(", ") { s -> if (s.label != null) "${s.name} (${s.label})" else s.name }

fun focusUidFor(sharers: List<ActiveSharer>): String? = sharers.singleOrNull()?.uid

// Tracks which family profiles have their sharing switch on so only a genuine off->on transition
// pings, and only once a fresh position puts them in the live bar (not when a quiet phone resumes).
// The first snapshot after process start seeds the set without pinging.
class SharerTracker {
    private var seeded = false
    private var lastSwitchOn = emptySet<String>()
    private var pendingPing = emptySet<String>()

    fun update(switchOnUids: Set<String>, activeUids: Set<String>): Boolean {
        if (!seeded) {
            seeded = true
            lastSwitchOn = switchOnUids
            pendingPing = emptySet()
            return false
        }
        val newlySwitchedOn = switchOnUids - lastSwitchOn
        pendingPing = (pendingPing + newlySwitchedOn) intersect switchOnUids
        lastSwitchOn = switchOnUids

        val readyToPing = pendingPing intersect activeUids
        pendingPing = pendingPing - readyToPing
        return readyToPing.isNotEmpty()
    }

    fun reset() {
        seeded = false
        lastSwitchOn = emptySet()
        pendingPing = emptySet()
    }
}

// Hand-off from tapping the sharing notification bar when exactly one family member is sharing.
object FocusMember {
    const val EXTRA_FOCUS_UID = "focusMemberUid"
    var uid by mutableStateOf<String?>(null)

    fun take(context: Context, intent: Intent?) {
        val target = intent?.getStringExtra(EXTRA_FOCUS_UID) ?: return
        intent.removeExtra(EXTRA_FOCUS_UID)
        if (Family.savedCode(context) == null) return
        uid = target
    }
}

// Single-bar sharing notification (ID = 1), shared by ShareService and the family snapshot listener
// so Mogar never shows two sharing bars at once.
object FamilySharingNotifier {
    const val NOTIFICATION_ID = 1
    const val CHANNEL_SILENT = "sharing"
    const val CHANNEL_ALERT = "family-sharing"
    // My own sharing bar (M, 2026-12-16). Default importance so the bar sits at the top of the shade,
    // expanded, and "Turn off" is one tap; under "Silent" (CHANNEL_SILENT, low) it was collapsed and
    // the button needed an expand first. No sound, no vibration: still silent. A new ID because an
    // existing channel's importance can't be raised in code. CHANNEL_SILENT stays for the
    // family-only bar, which has no button.
    const val CHANNEL_OWN = "sharing-own"
    private const val RECHECK_INTERVAL_MS = 60_000L
    private const val TURN_OFF_REQUEST = 2
    // Expanded bar: room for a long "Also sharing" list before it ellipsizes.
    private const val BIG_BODY_LINES = 6

    @Volatile var latestSharers: List<ActiveSharer> = emptyList()
    @Volatile private var screenOpen: Boolean = false
    val isScreenOpen get() = screenOpen

    private val tracker = SharerTracker()
    private val recheckHandler by lazy { Handler(Looper.getMainLooper()) }
    private var recheckScheduled = false
    private var appContext: Context? = null
    private var latestMembers: List<Member> = emptyList()
    private var lastRenderedSharers: List<ActiveSharer>? = null
    private var lastRenderedOwnSharing: Boolean? = null
    private var hasShownSwipeable = false

    private val recheckTick = Runnable {
        recheckScheduled = false
        val ctx = appContext ?: return@Runnable
        if (!screenOpen && !ShareService.isRunning) return@Runnable
        onMembers(ctx, latestMembers)
    }

    private fun syncRecheck() {
        val needed = latestSharers.isNotEmpty() && (screenOpen || ShareService.isRunning)
        if (needed && !recheckScheduled) {
            recheckScheduled = true
            recheckHandler.postDelayed(recheckTick, RECHECK_INTERVAL_MS)
        } else if (!needed && recheckScheduled) {
            recheckHandler.removeCallbacks(recheckTick)
            recheckScheduled = false
        }
    }

    fun setScreenOpen(open: Boolean) {
        screenOpen = open
        syncRecheck()
    }

    fun buildBarNotification(
        context: Context,
        ownSharing: Boolean,
        sharers: List<ActiveSharer>,
        ping: Boolean,
    ): Notification? {
        if (!ownSharing && sharers.isEmpty()) return null

        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_SILENT, context.getString(R.string.channel_sharing), NotificationManager.IMPORTANCE_LOW)
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ALERT, context.getString(R.string.channel_family_sharing), NotificationManager.IMPORTANCE_DEFAULT)
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_OWN, context.getString(R.string.channel_sharing_own), NotificationManager.IMPORTANCE_DEFAULT)
                .apply {
                    setSound(null, null)
                    enableVibration(false)
                }
        )

        val channelId = when {
            ping -> CHANNEL_ALERT
            ownSharing -> CHANNEL_OWN
            else -> CHANNEL_SILENT
        }
        val formatted = formatSharers(sharers)
        val (title, body) = when {
            ownSharing && sharers.isEmpty() ->
                context.getString(R.string.app_name) to context.getString(R.string.sharing_with, Family.familyLabel(context))
            ownSharing ->
                context.getString(R.string.sharing_your_location) to context.getString(R.string.also_sharing, formatted)
            else ->
                context.getString(R.string.family_sharing_title) to formatted
        }

        val focusUid = focusUidFor(sharers)
        val tapIntent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .apply { if (focusUid != null) putExtra(FocusMember.EXTRA_FOCUS_UID, focusUid) }
        val openApp = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            tapIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(openApp)
            .setOngoing(ownSharing)
            .setAutoCancel(!ownSharing)
            .setOnlyAlertOnce(!ping)
            .setSilent(!ping)

        // One tap off, no screen (M, 2026-12-16). Only while my own sharing is on: the family-only
        // bar has nothing of mine to turn off. The bar's own tap still opens the map.
        // The button is drawn inside our own layout, not added as a notification action: HyperOS
        // shows every notification collapsed and hides actions until it is expanded, and an app
        // cannot force it open (seen on his Xiaomi, 0.19.0). A button in the collapsed view shows
        // on every skin. Title and text stay set on the builder for the lock screen and TalkBack.
        if (ownSharing) {
            val turnOff = PendingIntent.getBroadcast(
                context,
                TURN_OFF_REQUEST,
                Intent(context, SharingOffReceiver::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            builder
                .setCustomContentView(barView(context, title, body, turnOff, bodyLines = 1))
                .setCustomBigContentView(barView(context, title, body, turnOff, bodyLines = BIG_BODY_LINES))
                .setStyle(NotificationCompat.DecoratedCustomViewStyle())
        } else if (sharers.isNotEmpty()) {
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(body))
        }
        return builder.build()
    }

    private fun barView(
        context: Context,
        title: String,
        body: String,
        turnOff: PendingIntent,
        bodyLines: Int,
    ): RemoteViews =
        RemoteViews(context.packageName, R.layout.notification_sharing_bar).apply {
            setTextViewText(R.id.bar_title, title)
            setTextViewText(R.id.bar_text, body)
            setInt(R.id.bar_text, "setMaxLines", bodyLines)
            setOnClickPendingIntent(R.id.bar_turn_off, turnOff)
        }

    fun onMembers(context: Context, allMembers: List<Member>) {
        appContext = context.applicationContext
        latestMembers = allMembers
        val myUid = FirebaseAuth.getInstance().currentUser?.uid
        val myPersonId = allMembers.firstOrNull { it.uid == myUid }?.personId
        val now = System.currentTimeMillis()
        val sharers = activeSharers(allMembers, myUid, myPersonId, now)
        val switchOnUids = switchOnProfileUids(allMembers, myUid, myPersonId, now)
        latestSharers = sharers

        val ping = tracker.update(switchOnUids, sharers.map { it.uid }.toSet())
        val ownSharing = ShareService.isRunning
        val manager = context.getSystemService(NotificationManager::class.java)

        if (!ownSharing && sharers.isEmpty()) {
            manager.cancel(NOTIFICATION_ID)
            lastRenderedSharers = emptyList()
            lastRenderedOwnSharing = false
            hasShownSwipeable = false
            syncRecheck()
            return
        }

        if (ownSharing) {
            if (ping || sharers != lastRenderedSharers || lastRenderedOwnSharing != true) {
                val notification = buildBarNotification(context, ownSharing = true, sharers = sharers, ping = ping)
                if (notification != null) {
                    manager.notify(NOTIFICATION_ID, notification)
                    lastRenderedSharers = sharers
                    lastRenderedOwnSharing = true
                    hasShownSwipeable = false
                }
            }
            syncRecheck()
            return
        }

        if (!manager.areNotificationsEnabled()) {
            syncRecheck()
            return
        }
        val currentlyPosted = manager.activeNotifications.any { it.id == NOTIFICATION_ID }
        val shouldPost = ping || !hasShownSwipeable || (currentlyPosted && sharers != lastRenderedSharers)
        if (shouldPost) {
            val notification = buildBarNotification(context, ownSharing = false, sharers = sharers, ping = ping)
            if (notification != null) {
                manager.notify(NOTIFICATION_ID, notification)
                lastRenderedSharers = sharers
                lastRenderedOwnSharing = false
                hasShownSwipeable = true
            }
        }
        syncRecheck()
    }

    fun onServiceStarted(context: Context) {
        appContext = context.applicationContext
        lastRenderedOwnSharing = true
        lastRenderedSharers = latestSharers
        hasShownSwipeable = false
        syncRecheck()
    }

    fun onServiceStopped(context: Context) {
        lastRenderedOwnSharing = false
        val sharers = latestSharers
        if (screenOpen && Family.savedCode(context) != null && sharers.isNotEmpty()) {
            val manager = context.getSystemService(NotificationManager::class.java)
            if (manager.areNotificationsEnabled()) {
                val notification = buildBarNotification(context, ownSharing = false, sharers = sharers, ping = false)
                if (notification != null) {
                    manager.notify(NOTIFICATION_ID, notification)
                    lastRenderedSharers = sharers
                    hasShownSwipeable = true
                }
            }
        }
        syncRecheck()
    }

    fun clear(context: Context) {
        if (recheckScheduled) {
            recheckHandler.removeCallbacks(recheckTick)
            recheckScheduled = false
        }
        tracker.reset()
        latestMembers = emptyList()
        latestSharers = emptyList()
        lastRenderedSharers = null
        lastRenderedOwnSharing = null
        hasShownSwipeable = false
        context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
    }
}
