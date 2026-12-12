package io.github.menadion.magus

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import com.google.firebase.auth.FirebaseAuth
import java.util.Locale

data class ActiveSharer(val uid: String, val name: String, val label: String?)

// Other family members currently sharing their location, folded per profile so paired phones count
// once and carry the active phone's sharingLabel.
fun activeSharers(allMembers: List<Member>, myUid: String?, myPersonId: String?): List<ActiveSharer> {
    val others = if (myUid == null) allMembers else allMembers.filter { it.uid != myUid }
    return profileMembers(others, myPersonId)
        .filter { it.sharing }
        .sortedBy { it.name.lowercase(Locale.ROOT) }
        .map { ActiveSharer(it.uid, it.name, it.sharingLabel?.trim()?.ifBlank { null }) }
}

fun formatSharers(sharers: List<ActiveSharer>): String =
    sharers.joinToString(", ") { s -> if (s.label != null) "${s.name} (${s.label})" else s.name }

fun focusUidFor(sharers: List<ActiveSharer>): String? = sharers.singleOrNull()?.uid

// Tracks which family UIDs are currently sharing so only genuinely new arrivals ping.
// The first snapshot after process start seeds the set without pinging.
class SharerTracker {
    private var seeded = false
    private var lastUids = emptySet<String>()

    fun update(uids: Set<String>): Boolean {
        if (!seeded) {
            seeded = true
            lastUids = uids
            return false
        }
        val newlySharing = (uids - lastUids).isNotEmpty()
        lastUids = uids
        return newlySharing
    }

    fun reset() {
        seeded = false
        lastUids = emptySet()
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

    @Volatile var latestSharers: List<ActiveSharer> = emptyList()
    @Volatile var screenOpen: Boolean = false

    private val tracker = SharerTracker()
    private var lastRenderedSharers: List<ActiveSharer>? = null
    private var lastRenderedOwnSharing: Boolean? = null
    private var hasShownSwipeable = false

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

        val channelId = if (ping) CHANNEL_ALERT else CHANNEL_SILENT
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

        if (sharers.isNotEmpty()) {
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(body))
        }
        return builder.build()
    }

    fun onMembers(context: Context, allMembers: List<Member>) {
        val myUid = FirebaseAuth.getInstance().currentUser?.uid
        val myPersonId = allMembers.firstOrNull { it.uid == myUid }?.personId
        val sharers = activeSharers(allMembers, myUid, myPersonId)
        latestSharers = sharers

        val ping = tracker.update(sharers.map { it.uid }.toSet())
        val ownSharing = ShareService.isRunning
        val manager = context.getSystemService(NotificationManager::class.java)

        if (!ownSharing && sharers.isEmpty()) {
            manager.cancel(NOTIFICATION_ID)
            lastRenderedSharers = emptyList()
            lastRenderedOwnSharing = false
            hasShownSwipeable = false
            return
        }

        if (ownSharing) {
            if (ping || sharers != lastRenderedSharers || lastRenderedOwnSharing != true) {
                val notification = buildBarNotification(context, ownSharing = true, sharers = sharers, ping = ping) ?: return
                manager.notify(NOTIFICATION_ID, notification)
                lastRenderedSharers = sharers
                lastRenderedOwnSharing = true
                hasShownSwipeable = false
            }
            return
        }

        if (!manager.areNotificationsEnabled()) return
        val currentlyPosted = manager.activeNotifications.any { it.id == NOTIFICATION_ID }
        val shouldPost = ping || !hasShownSwipeable || (currentlyPosted && sharers != lastRenderedSharers)
        if (shouldPost) {
            val notification = buildBarNotification(context, ownSharing = false, sharers = sharers, ping = ping) ?: return
            manager.notify(NOTIFICATION_ID, notification)
            lastRenderedSharers = sharers
            lastRenderedOwnSharing = false
            hasShownSwipeable = true
        }
    }

    fun onServiceStarted(context: Context) {
        lastRenderedOwnSharing = true
        lastRenderedSharers = latestSharers
        hasShownSwipeable = false
    }

    fun onServiceStopped(context: Context) {
        lastRenderedOwnSharing = false
        val sharers = latestSharers
        if (screenOpen && Family.savedCode(context) != null && sharers.isNotEmpty()) {
            val manager = context.getSystemService(NotificationManager::class.java)
            if (manager.areNotificationsEnabled()) {
                val notification = buildBarNotification(context, ownSharing = false, sharers = sharers, ping = false) ?: return
                manager.notify(NOTIFICATION_ID, notification)
                lastRenderedSharers = sharers
                hasShownSwipeable = true
            }
        }
    }

    fun clear(context: Context) {
        tracker.reset()
        latestSharers = emptyList()
        lastRenderedSharers = null
        lastRenderedOwnSharing = null
        hasShownSwipeable = false
        context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
    }
}
