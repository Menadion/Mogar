package io.github.menadion.magus

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat

// A phone that was not in the family the last time this one looked. linkedTo is whose second phone it
// is, null for a person of their own; mine is a phone linked to my own profile.
data class Newcomer(val uid: String, val name: String, val linkedTo: String?, val mine: Boolean)

// Everyone in members this phone has not seen before. A phone linked to someone already here counts
// too: a way in that told nobody would be the one a stranger used.
fun newcomers(known: Set<String>, members: List<Member>, myUid: String): List<Newcomer> {
    val myPersonId = members.firstOrNull { it.uid == myUid }?.personId
    return members.filter { it.uid != myUid && it.uid !in known }.map { new ->
        val sameProfile = if (new.personId == null) emptyList()
        else members.filter { it.uid != new.uid && it.personId == new.personId }.sortedBy { it.pairedAtMillis ?: -1L }
        Newcomer(
            uid = new.uid,
            // The name they are about to have: joining gives a held name a number a moment after the
            // record appears, and "Mamie joined" would point at the Mamie already here.
            name = Family.freeName(new.name, members.filter { it.uid != new.uid }.map { it.name }),
            linkedTo = sameProfile.firstOrNull { it.name.isNotBlank() }?.name,
            mine = myPersonId != null && new.personId == myPersonId,
        )
    }
}

// Tells this phone when someone joins the family (M's call, 2026-12-24): a notification on phones that
// are sharing, since those have the family's records open in the background, and on the rest the next
// time Mogar is opened. There is no server that could wake them.
//
// Who has been seen is kept on the phone, so nobody is announced twice or missed while Mogar is
// closed. Someone who is gone from the family is dropped from it: if they come back, that is news.
object JoinNotices {
    private const val CHANNEL_ID = "family-joined"
    private const val NOTIFICATION_ID = 5
    private const val KEY = "knownMembers"

    // Said on the map instead, when notifications are off for Mogar. MainActivity shows and clears it.
    var onMap by mutableStateOf<String?>(null)

    // Only with the server's own list, never this phone's stored copy, which can be old or empty.
    fun onMembers(context: Context, members: List<Member>, myUid: String?) {
        if (myUid == null || members.none { it.uid == myUid }) return
        val prefs = context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
        val here = members.map { it.uid }.toSet()
        // The first look after joining, or after the update that brought this: everyone is new to this
        // phone and none of it is news.
        val known = prefs.getStringSet(KEY, null)?.toSet()
        if (known == here) return
        // Someone gone again takes their notification with them.
        val manager = context.getSystemService(NotificationManager::class.java)
        known.orEmpty().filter { it !in here }.forEach { manager.cancel(it, NOTIFICATION_ID) }
        val new = if (known == null) emptyList() else newcomers(known, members, myUid)
        val told = new.isEmpty() || tell(context, new)
        prefs.edit().putStringSet(KEY, if (told) here else here - new.map { it.uid }.toSet()).apply()
    }

    fun forget(context: Context) {
        context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE).edit().remove(KEY).apply()
        onMap = null
    }

    // False when there was nowhere to say it: notifications off and the map not open. They then stay
    // unseen, and are told about the next time the map is.
    private fun tell(context: Context, new: List<Newcomer>): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) {
            if (!FamilySharingNotifier.isScreenOpen) return false
            onMap = new.joinToString("\n") { title(context, it) }
            return true
        }
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.channel_joined), NotificationManager.IMPORTANCE_DEFAULT)
        )
        for (person in new) {
            val body = context.getString(R.string.joined_text)
            val open = Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            // One slot each (the tag), so two people joining are two notifications.
            manager.notify(
                person.uid,
                NOTIFICATION_ID,
                NotificationCompat.Builder(context, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                    .setContentTitle(title(context, person))
                    .setContentText(body)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                    .setContentIntent(
                        PendingIntent.getActivity(
                            context, NOTIFICATION_ID, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                        ),
                    )
                    .setAutoCancel(true)
                    .build(),
            )
        }
        return true
    }

    private fun title(context: Context, person: Newcomer): String = when {
        person.mine -> context.getString(R.string.joined_phone_mine)
        person.linkedTo != null -> context.getString(R.string.joined_phone, person.linkedTo)
        else -> context.getString(R.string.joined_title, person.name.ifBlank { "?" })
    }
}
