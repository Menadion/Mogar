package io.github.menadion.magus

import com.google.firebase.firestore.Blob
import android.util.Base64
import android.content.Context
import android.location.Location
import android.os.BatteryManager
import android.util.Log
import com.google.android.gms.tasks.Task
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import java.security.SecureRandom
import java.util.Locale
import java.util.UUID

// One family member as the map sees them.
data class Member(
    val uid: String,
    val name: String,
    val lat: Double?, // null until the first position arrives; never faked
    val lng: Double?,
    val battery: Int?,
    val updatedAtMillis: Long?,
    val sharing: Boolean,
    val diag: Map<String, Any?>? = null, // see Diagnostics
    val photo: ByteArray? = null, // small JPEG, see Photos
    val phone: String? = null, // +639XXXXXXXXX, optional, see Phone
    val joinedAtMillis: Long? = null, // when the record was made; old records have none
    val personId: String? = null, // links phones that are the same person; null if unpaired
    val pairedAtMillis: Long? = null, // when this phone was linked; null for the anchor (rank 0)
    val sharingLabel: String? = null, // optional label from the sharing reminder that turned sharing on
    val trail: List<TrailPoint> = emptyList(), // 8-hour GPS breadcrumb trail, see Trail
)

// Everything the app knows about "my family": what's saved on this phone, and what's in Firebase.
//
// In Firebase:
//   families/{address}                 family name, who made it, and when
//   families/{address}/members/{uid}   name, sharing on/off, latest location, battery, last seen,
//                                      picture and phone number (both optional)
//                                      (overwritten, never a history)
//   families/{address}/private/joinCode  the current code, once it has been changed
//   codes/{code}                       the address a changed code leads to
//
// The address is the family's first code, and stays its address for good. Changing the code (M's
// calls, 2026-12-24) changes only what lets a new phone in, so phones already in the family, updated
// or not, have nowhere to move to. savedCode is the address; joinCode is the code to give someone.
object Family {
    // No I or O, so nobody reads a 1 or a 0 by mistake.
    private const val CODE_LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZ"
    private val codeRandom = SecureRandom()

    fun randomCode(): String = String(CharArray(6) { CODE_LETTERS[codeRandom.nextInt(CODE_LETTERS.length)] })

    // What a typed or pasted code is cleaned to: only letters a code can hold, so "abc-def" works.
    fun cleanCode(raw: String): String = raw.uppercase().filter { it in CODE_LETTERS }.take(6)

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
    private val db get() = FirebaseFirestore.getInstance()
    private fun joinCodeRef(address: String) =
        db.collection("families").document(address).collection("private").document("joinCode")
    private fun lookupRef(code: String) = db.collection("codes").document(code)

    // Every write this phone makes to its own member record goes through these two, so each one
    // carries seenAt, the server's time of the write (see Expiry). A write that skipped it would
    // break nothing at once; it would just stop counting as a check-in. FamilyWritesTest holds this.
    private fun stamp(fields: Map<String, Any?>): Map<String, Any?> =
        fields + (Expiry.SEEN_AT to FieldValue.serverTimestamp())
    private fun DocumentReference.stampSet(fields: Map<String, Any?>, merge: Boolean = true): Task<Void> =
        if (merge) set(stamp(fields), SetOptions.merge()) else set(stamp(fields))
    private fun DocumentReference.stampUpdate(fields: Map<String, Any?>): Task<Void> = update(stamp(fields))

    // This phone's pairing, kept here as well as in Firestore, so a record cleared as expired can be
    // written back with its pairing (M's call, 2026-12-08). Firestore was the only copy before.
    private fun cachePairing(context: Context, personId: String?, child: Boolean) {
        prefs(context).edit().putString("personId", personId).putBoolean("pairedChild", child).apply()
    }

    // Set while leave() runs, so refresh() never writes back the record leave() has just deleted.
    @Volatile private var leaving = false

    fun savedName(context: Context): String? = prefs(context).getString("name", null)
    fun savedCode(context: Context): String? = prefs(context).getString("familyCode", null)
    fun savedFamilyName(context: Context): String? = prefs(context).getString("familyName", null)

    // The code that lets a new phone in: the one it was last changed to, or the address while it never
    // has been. Read from a composable, it follows a change made on any phone (see listenJoinCode).
    private var joinCodeState by mutableStateOf<String?>(null)
    private var joinCodeLoaded = false

    private fun changedCode(context: Context): String? {
        if (!joinCodeLoaded) {
            joinCodeState = prefs(context).getString("joinCode", null)
            joinCodeLoaded = true
        }
        return joinCodeState
    }

    fun joinCode(context: Context): String? = changedCode(context) ?: savedCode(context)

    private fun saveJoinCode(context: Context, code: String?) {
        if (code != changedCode(context)) prefs(context).edit().putString("joinCode", code).apply()
        joinCodeState = code
    }

    // The family this phone was put out of, by its label, until they have been told so. Kept on the
    // phone, since it is usually found out by the daily check-in with no screen open.
    private var removedState by mutableStateOf<String?>(null)
    private var removedLoaded = false

    fun removedFrom(context: Context): String? {
        if (!removedLoaded) {
            removedState = prefs(context).getString("removedFrom", null)
            removedLoaded = true
        }
        return removedState
    }

    private fun setRemovedFrom(context: Context, label: String?) {
        prefs(context).edit().putString("removedFrom", label).apply()
        removedState = label
        removedLoaded = true
    }

    fun removalSeen(context: Context) = setRemovedFrom(context, null)

    // The longest a family name may be when typed (M, 2026-11-23; measured basis in the Build Log:
    // about 17 characters fit a line on a 360dp phone once " Family" is added).
    const val FAMILY_NAME_MAX = 16

    // Typing past the cap does nothing, silently. The limit is the cap or the name's current length,
    // whichever is longer, so a name already over the cap (created before the cap existed) can still be
    // shortened by deleting but never grown, and is never cut behind the user's back.
    fun capFamilyName(previous: String, typed: String): String =
        typed.take(maxOf(FAMILY_NAME_MAX, previous.length))

    const val MEMBER_NAME_MAX = 16

    // Same cap rule as family names: typing/pasting cannot grow past 16, while an existing longer
    // name can still be shortened by deleting.
    fun capMemberName(previous: String, typed: String): String =
        typed.take(maxOf(MEMBER_NAME_MAX, previous.length))

    fun normalizeName(name: String): String =
        name.trim().replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)

    fun isNameTaken(candidate: String, existingNames: Collection<String>, reserved: String = "You"): Boolean {
        val normalized = normalizeName(candidate)
        if (normalized.isEmpty()) return false
        if (normalized == normalizeName(reserved)) return true
        return existingNames.any { normalizeName(it) == normalized }
    }
    fun savedPhone(context: Context): String? = prefs(context).getString("phone", null)
    fun savedSharingLabel(context: Context): String? = prefs(context).getString("sharingLabel", null)
    // The sharing switch lives here and nowhere else, so every screen and the phone's own location
    // switch agree on it. Read from a composable, it makes that screen follow a change made
    // anywhere: the pill, a declined location box, or the phone's switch flipping while Mogar is
    // open. The map screen used to remember its own copy, which nothing outside it could reach.
    private var sharingState by mutableStateOf(true)
    private var sharingLoaded = false

    fun isSharing(context: Context): Boolean {
        if (!sharingLoaded) {
            sharingState = prefs(context).getBoolean("sharing", true)
            sharingLoaded = true
        }
        return sharingState
    }

    // True when Mogar switched sharing off itself, because the phone could not report a position:
    // location turned off, or the permission refused. Only pauseForPhone sets it, and any tap on
    // the pill clears it, so sharing they turned off themselves is never turned back on for them.
    fun offByPhone(context: Context): Boolean = prefs(context).getBoolean("sharingOffByPhone", false)

    private fun writeSharing(context: Context, on: Boolean, offByPhone: Boolean) {
        prefs(context).edit()
            .putBoolean("sharing", on)
            .putBoolean("sharingOffByPhone", offByPhone)
            .apply()
        sharingState = on
        sharingLoaded = true
        if (!on) TrailStore.markOff(context)
    }

    private fun save(context: Context, name: String, code: String, familyName: String?, phone: String?, joinCode: String? = null) {
        saveJoinCode(context, joinCode)
        setRemovedFrom(context, null)
        JoinNotices.forget(context)
        prefs(context).edit()
            .putString("name", name)
            .putString("phone", phone)
            .putString("familyCode", code)
            .putString("familyName", familyName)
            .putBoolean("sharing", true)
            .putBoolean("sharingOffByPhone", false)
            .remove("personId")
            .remove("pairedChild")
            .remove("sharingLabel")
            .apply()
        sharingState = true
        sharingLoaded = true
    }

    // This phone is in no family any more. The name, number and picture stay for next time, and sharing
    // is back on for whatever family comes next.
    private fun forgetFamily(context: Context) {
        prefs(context).edit()
            .remove("familyCode")
            .remove("familyName")
            .remove("personId")
            .remove("pairedChild")
            .remove("sharingLabel")
            .putBoolean("sharing", true)
            .putBoolean("sharingOffByPhone", false)
            .apply()
        saveJoinCode(context, null)
        JoinNotices.forget(context)
        TrailStore.clear(context)
        sharingState = true
        sharingLoaded = true
    }

    // "Santos Family", or "your Family" for a family made before names existed.
    fun familyLabel(context: Context, name: String? = savedFamilyName(context)): String =
        if (name.isNullOrBlank()) context.getString(R.string.family_label_yours)
        else context.getString(R.string.family_label_named, name)

    // Turns my sharing on or off, on this phone and for everyone else's map (green or grey dot).
    // Tapping the pill is a real choice either way, so it clears the "Mogar switched this off"
    // flag: an off they chose themselves is never undone when the phone's location comes back.
    fun setSharing(context: Context, on: Boolean, label: String? = null) {
        val clean = if (on) label?.trim()?.ifBlank { null }?.take(SharingReminders.LABEL_MAX) else null
        writeSharing(context, on, offByPhone = false)
        prefs(context).edit().apply {
            if (clean == null) remove("sharingLabel") else putString("sharingLabel", clean)
        }.apply()
        pushSharing(context, on, clean)
    }

    // Switches sharing off because this phone cannot report a position, and remembers that it was
    // Mogar's doing. Stopping the sharer takes its permanent "sharing your location" notification
    // with it, so nothing is left claiming to send a location that is not being sent.
    //
    // wantedOn: they have just tapped the pill on and the phone refused. Sharing is already off, so
    // there is nothing to switch, but the flag is still set: their wish stands, and the phone's
    // location coming back later honours it instead of making them tap again.
    fun pauseForPhone(context: Context, wantedOn: Boolean = false) {
        if (!isSharing(context) && !wantedOn) return
        writeSharing(context, on = false, offByPhone = true)
        prefs(context).edit().remove("sharingLabel").apply()
        pushSharing(context, false, null)
        ShareService.stop(context)
    }

    // Puts sharing back on once the phone can report a position again, but only where Mogar was the
    // one that switched it off. Their last real choice was on, so this restores it rather than
    // deciding for them. Returns whether it did anything, so the screen can say so.
    fun resumeAfterPhone(context: Context): Boolean {
        if (!offByPhone(context)) return false
        writeSharing(context, on = true, offByPhone = false)
        pushSharing(context, true, savedSharingLabel(context))
        return true
    }

    private fun pushSharing(context: Context, on: Boolean, label: String? = null) {
        val code = savedCode(context) ?: return
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        db.collection("families").document(code).collection("members").document(uid)
            .stampSet(mapOf("sharing" to on, "sharingLabel" to (label ?: FieldValue.delete())))
            .addOnSuccessListener { Log.d("Mogar", "sharing=$on saved") }
            .addOnFailureListener { Log.w("Mogar", "sharing=$on failed", it) }
    }

    // Signs in anonymously if this phone hasn't yet, and returns this phone's ID.
    suspend fun myId(): String {
        val auth = FirebaseAuth.getInstance()
        auth.currentUser?.let { return it.uid }
        return auth.signInAnonymously().await().user!!.uid
    }

    // Makes a new family with a fresh code, adds me to it, and returns the code.
    suspend fun create(context: Context, name: String, familyName: String, phone: String? = null): String {
        if (isNameTaken(name, emptyList(), context.getString(R.string.you))) {
            error(context.getString(R.string.name_already_taken))
        }
        val uid = myId()
        repeat(5) {
            val code = randomCode()
            val family = db.collection("families").document(code)
            if (!family.get().await().exists() && !lookupRef(code).get().await().exists()) {
                family.set(
                    mapOf("name" to familyName, "createdBy" to uid, "createdAt" to FieldValue.serverTimestamp())
                ).await()
                family.collection("members").document(uid).stampSet(memberFields(context, name, phone), merge = false).await()
                save(context, name, code, familyName, phone)
                return code
            }
        }
        error(context.getString(R.string.no_free_code))
    }

    // Joins an existing family. Fails if no family has that code, or has it no longer. A code that has
    // a lookup is a changed one; any other is the address itself, which works until the first change.
    suspend fun join(context: Context, name: String, typedCode: String, phone: String? = null) {
        val reserved = context.getString(R.string.you)
        if (isNameTaken(name, emptyList(), reserved)) {
            error(context.getString(R.string.name_already_taken))
        }
        val typed = typedCode.trim().uppercase()
        val uid = myId()
        val changedTo = lookupRef(typed).get().await().getString("family")
        val code = changedTo ?: typed
        val family = db.collection("families").document(code)
        val found = family.get().await()
        if (!found.exists()) error(context.getString(R.string.no_family_with_code, typed))
        val memberRef = family.collection("members").document(uid)
        val proof = if (changedTo != null) mapOf("joinCode" to typed) else emptyMap()
        try {
            memberRef.stampSet(memberFields(context, name, phone) + proof).await()
        } catch (e: FirebaseFirestoreException) {
            if (!e.refused) throw e
            error(context.getString(R.string.code_changed, typed))
        }
        val docs = try {
            family.collection("members").get(Source.SERVER).await().documents
        } catch (e: Exception) {
            runCatching { memberRef.delete().await() }
            throw e
        }
        val otherNames = docs.filter { it.id != uid }.mapNotNull { it.getString("name") }
        if (isNameTaken(name, otherNames, reserved)) {
            runCatching { memberRef.delete().await() }
            error(context.getString(R.string.name_already_taken))
        }
        save(context, name, code, found.getString("name"), phone, joinCode = if (changedTo != null) typed else null)
    }

    private val FirebaseFirestoreException.refused get() = code == FirebaseFirestoreException.Code.PERMISSION_DENIED

    // A new member's record: the number only when one was typed, and the picture this phone kept
    // from before, so leaving and rejoining doesn't lose it (M's call, 2026-09-26).
    private fun memberFields(context: Context, name: String, phone: String?): Map<String, Any> =
        mutableMapOf<String, Any>("name" to name, "sharing" to true, "joinedAt" to FieldValue.serverTimestamp()).apply {
            if (phone != null) put("phone", phone)
            savedPhoto(context)?.let { put("photo", Blob.fromBytes(it)) }
        }

    // Sets or removes my phone number, for the family's cards and this phone's own card.
    suspend fun setPhone(context: Context, phone: String?) {
        val code = savedCode(context) ?: return
        val uid = myId()
        val value: Any = phone ?: FieldValue.delete()
        db.collection("families").document(code).collection("members").document(uid)
            .stampSet(mapOf("phone" to value)).await()
        prefs(context).edit().putString("phone", phone).apply()
    }

    // Changes my name, on this phone and for everyone else's map.
    suspend fun rename(context: Context, name: String) {
        val reserved = context.getString(R.string.you)
        if (isNameTaken(name, emptyList(), reserved)) {
            error(context.getString(R.string.name_already_taken))
        }
        val code = savedCode(context) ?: return
        val uid = myId()
        val membersCol = db.collection("families").document(code).collection("members")
        val docs = membersCol.get(Source.SERVER).await().documents
        val myPersonId = docs.firstOrNull { it.id == uid }?.getString("personId")
        val otherNames = docs
            .filter { it.id != uid && (myPersonId == null || it.getString("personId") != myPersonId) }
            .mapNotNull { it.getString("name") }
        if (isNameTaken(name, otherNames, reserved)) {
            error(context.getString(R.string.name_already_taken))
        }
        membersCol.document(uid).stampSet(mapOf("name" to name)).await()
        prefs(context).edit().putString("name", name).apply()
    }

    // Sets or removes my profile picture, for everyone's map and this phone's own dot.
    suspend fun setPhoto(context: Context, bytes: ByteArray?) {
        val code = savedCode(context) ?: return
        val uid = myId()
        val value: Any = if (bytes == null) FieldValue.delete() else Blob.fromBytes(bytes)
        db.collection("families").document(code).collection("members").document(uid)
            .stampSet(mapOf("photo" to value)).await()
        cachePhoto(context, bytes)
    }

    // My own dot is drawn outside Compose, so it reads the picture from here.
    fun savedPhoto(context: Context): ByteArray? =
        prefs(context).getString("photo", null)?.let { Base64.decode(it, Base64.NO_WRAP) }

    fun cachePhoto(context: Context, bytes: ByteArray?) {
        val editor = prefs(context).edit()
        if (bytes == null) editor.remove("photo") else editor.putString("photo", Base64.encodeToString(bytes, Base64.NO_WRAP))
        editor.apply()
    }

    // Changes the family's name for everyone. Only its creator may; the rules check that too.
    suspend fun renameFamily(context: Context, name: String) {
        val code = savedCode(context) ?: return
        db.collection("families").document(code).update("name", name).await()
        prefs(context).edit().putString("familyName", name).apply()
    }

    // Follows the family itself: its name (a rename by the creator shows up here too) and who made it.
    fun listenFamily(context: Context, onChange: (name: String?, createdBy: String?) -> Unit): ListenerRegistration? {
        val code = savedCode(context) ?: return null
        return db.collection("families").document(code).addSnapshotListener { snapshot, _ ->
            if (snapshot == null) return@addSnapshotListener
            val name = snapshot.getString("name")
            if (name != null && name != savedFamilyName(context)) {
                prefs(context).edit().putString("familyName", name).apply()
            }
            onChange(name, snapshot.getString("createdBy"))
        }
    }

    // Follows the current code, for the family page and for the day this phone has to write its record
    // back (see refresh). Only members can read it.
    fun listenJoinCode(context: Context): ListenerRegistration? {
        val code = savedCode(context) ?: return null
        return joinCodeRef(code).addSnapshotListener { snapshot, _ ->
            if (snapshot == null || savedCode(context) != code) return@addSnapshotListener
            if (snapshot.exists() || !snapshot.metadata.isFromCache) saveJoinCode(context, snapshot.getString("code"))
        }
    }

    // Gives the family a new code and returns it; the old one lets nobody in from then on. With
    // removing, that person goes from the family in the same write, so there is no moment when they are
    // out but the code they know still works. Only the family's creator may; the rules check that too.
    //
    // A transaction and not a batch, for a bad connection, where the server's answer can get lost after
    // it has done what was asked. Firebase then runs it again, and the rules refuse the repeat, because
    // the first one already changed things: the code had changed and the dialog said it had not (found
    // 2026-12-24). Here the repeat reads the code first, sees its own, and is done. Offline it fails at
    // once, where a batch would wait on the phone and change the code whenever the signal came back.
    suspend fun changeCode(context: Context, removing: String? = null): String {
        val address = savedCode(context) ?: error(context.getString(R.string.not_in_family))
        val uid = myId()
        val members = db.collection("families").document(address).collection("members")
        val gone = if (removing == null) emptyList() else removalOf(
            removing, members.get(Source.SERVER).await().documents.map { it.id to it.getString("personId") }, uid,
        )
        repeat(5) {
            val code = randomCode()
            val done = db.runTransaction { change ->
                val old = change.get(joinCodeRef(address)).getString("code")
                if (old == code) return@runTransaction true
                if (change.get(lookupRef(code)).exists() ||
                    change.get(db.collection("families").document(code)).exists()
                ) return@runTransaction false
                gone.forEach { change.delete(members.document(it)) }
                change.set(joinCodeRef(address), mapOf("code" to code, "changedAt" to FieldValue.serverTimestamp()))
                change.set(lookupRef(code), mapOf("family" to address))
                if (old != null) change.delete(lookupRef(old))
                true
            }.await()
            if (done) {
                saveJoinCode(context, code)
                return code
            }
        }
        error(context.getString(R.string.no_free_code))
    }

    // The records that go when target is removed: every phone of that person's, or, for a phone linked
    // to my own profile, just that phone. Never this one. members is each record's uid and personId.
    fun removalOf(target: String, members: List<Pair<String, String?>>, myUid: String): List<String> {
        val person = members.firstOrNull { it.first == target }?.second
        val mine = members.firstOrNull { it.first == myUid }?.second
        return members.filter { (uid, personId) ->
            uid != myUid && (uid == target || (person != null && person != mine && personId == person))
        }.map { it.first }
    }

    // Leaves the family: my record goes from Firebase, this phone forgets the family (forgetFamily).
    // A leaving creator hands the family on to whoever was seen most recently (skips phones that
    // uninstalled without leaving), so the last one left is always the creator; when that last one
    // leaves, the family itself is deleted too (M's calls, 2026-09-26).
    suspend fun leave(context: Context) {
        val code = savedCode(context) ?: return
        leaving = true
        try {
            val uid = myId()
            val family = db.collection("families").document(code)
            val isCreator = family.get().await().getString("createdBy") == uid
            val others = if (isCreator) family.collection("members").get().await().documents.filter { it.id != uid } else emptyList()
            if (isCreator && others.isNotEmpty()) {
                val next = others.maxBy { it.getTimestamp("updatedAt")?.toDate()?.time ?: 0L }
                family.update("createdBy", next.id).await()
            }
            // Read before my record goes, since only a member can.
            val current = if (isCreator && others.isEmpty())
                runCatching { joinCodeRef(code).get().await().getString("code") }.getOrNull() else null
            family.collection("members").document(uid).delete().await()
            // A refused delete only leaves an empty family behind; the leaving still goes through.
            if (isCreator && others.isEmpty()) runCatching {
                val batch = db.batch()
                if (current != null) batch.delete(joinCodeRef(code)).delete(lookupRef(current))
                batch.delete(family).commit().await()
            }
            forgetFamily(context)
        } finally {
            leaving = false
        }
    }

    // Checks this phone in (see Expiry): run by the daily job and on every app open, so a phone with
    // sharing off, which otherwise writes nothing, still counts as installed.
    //
    // If the record is gone, cleared by another member as expired (a phone off for two weeks), or
    // came back thin (a location send after the clearing recreates it with only name and position),
    // it is written back whole from what this phone kept: name, sharing, number, picture and
    // pairing (M's call, 2026-12-08). joinedAt marks a whole record, since every join writes it.
    // The position is not restored: the next location send brings a current one.
    //
    // It is also how a phone finds out it was removed. That looks the same as expired from here, no
    // record, but the code changed with it, so the write back is refused. A phone that expired and
    // missed a change of code ends the same way: it needs the new one too.
    suspend fun refresh(context: Context) {
        val code = savedCode(context) ?: return
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        val ref = db.collection("families").document(code).collection("members").document(uid)
        // A phone whose record is gone is no longer a member, so the rules refuse it even its own
        // record (read needs isMember). That refusal is the "gone" answer, not a failure: found on
        // the emulator 2026-12-08, where treating it as one left a cleared record never written back.
        val mine = try {
            ref.get(Source.SERVER).await()
        } catch (e: FirebaseFirestoreException) {
            if (!e.refused) throw e
            null
        }
        // Left, or leaving, while the read was out: writing now would bring the member back.
        if (leaving || savedCode(context) != code) return
        if (mine != null && mine.exists() && mine.contains("joinedAt")) {
            cachePairing(context, mine.getString("personId"), child = mine.contains("pairedAt"))
            ref.stampSet(emptyMap()).await()
            val current = joinCodeRef(code).get(Source.SERVER).await().getString("code")
            if (savedCode(context) == code) saveJoinCode(context, current)
            return
        }
        val prefs = prefs(context)
        val whole = mutableMapOf<String, Any?>(
            "name" to (savedName(context) ?: ""),
            "sharing" to isSharing(context),
            "joinedAt" to FieldValue.serverTimestamp(),
        )
        savedPhone(context)?.let { whole["phone"] = it }
        savedPhoto(context)?.let { whole["photo"] = Blob.fromBytes(it) }
        prefs.getString("personId", null)?.let { personId ->
            whole["personId"] = personId
            if (prefs.getBoolean("pairedChild", false)) whole["pairedAt"] = FieldValue.serverTimestamp()
        }
        changedCode(context)?.let { whole["joinCode"] = it }
        try {
            ref.stampSet(whole).await()
        } catch (e: FirebaseFirestoreException) {
            // Being refused is only taken for being out of the family while the server answers this
            // phone's other questions. If it refuses everything (a login it no longer accepts, a mistake
            // in the rules), that says nothing about this family, and nobody is put out of theirs.
            if (!e.refused) throw e
            // In a transaction, which always asks the server: a plain read can be answered from the
            // family's record this phone already follows.
            db.runTransaction { it.get(db.collection("families").document(code)) }.await()
            if (leaving || savedCode(context) != code) return
            Log.i("Mogar", "no longer in the family")
            val label = familyLabel(context)
            ShareService.stop(context)
            forgetFamily(context)
            FamilySharingNotifier.clear(context)
            setRemovedFrom(context, label)
            return
        }
        Log.i("Mogar", "member record written back whole (was ${if (mine?.exists() == true) "thin" else "gone"})")
    }

    // Something the server just said reads as if this phone's record is gone: a refused location, or
    // the family's list without it. refresh finds out which, and puts it back or lets go of the family.
    private val background = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var checking = false

    private fun checkStillIn(context: Context) {
        if (checking || leaving) return
        checking = true
        val app = context.applicationContext
        background.launch {
            try {
                refresh(app)
            } catch (e: Exception) {
                Log.w("Mogar", "could not check whether this phone is still in the family", e)
            } finally {
                checking = false
            }
        }
    }

    // Overwrites my latest location and piggybacks the rolling 8-hour trail onto the same write.
    // recordTrail is false when the map screen uploads while ShareService is already recording,
    // so MapLibre's raw LocationManager feed never interleaves with Google Fused GPS fixes.
    fun sendLocation(context: Context, location: Location, recordTrail: Boolean = true) {
        if (!isSharing(context)) return
        val code = savedCode(context) ?: return
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        if (recordTrail) TrailStore.record(context, location)
        val battery = (context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager)
            .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val trail = TrailStore.current(context)
        db.collection("families").document(code).collection("members").document(uid).stampSet(
            mapOf(
                "name" to savedName(context),
                "lat" to location.latitude,
                "lng" to location.longitude,
                "battery" to battery,
                "sharing" to true,
                "updatedAt" to FieldValue.serverTimestamp(),
                "trail" to (Trail.encode(trail) ?: FieldValue.delete()),
                "trailOffs" to (Trail.encodeOffs(trail) ?: FieldValue.delete()),
                // Only with consent (see Consent). Left out entirely otherwise; the merge below
                // means leaving it out never overwrites, so a "no" is cleared by clearDiagnostics.
            ) + if (Consent.allowed(context)) mapOf("diag" to Diagnostics.snapshot(context)) else emptyMap(),
        ).addOnFailureListener {
            Log.w("Mogar", "location not taken", it)
            if ((it as? FirebaseFirestoreException)?.refused == true) checkStillIn(context)
        }
    }

    // Removes the diagnostics this phone already sent. Called when someone answers no, or changes
    // their mind in Settings, so the answer reaches backwards and not just forwards.
    fun clearDiagnostics(context: Context) {
        val code = savedCode(context) ?: return
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        db.collection("families").document(code).collection("members").document(uid)
            .stampUpdate(mapOf("diag" to FieldValue.delete()))
            .addOnFailureListener { Log.w("Mogar", "could not clear diagnostics", it) }
    }

    // Calls onChange with everyone in my family, every time anyone's changes. Someone who has joined but
    // not yet sent a location comes through with lat and lng null.
    fun listen(context: Context, onChange: (List<Member>) -> Unit): ListenerRegistration? {
        val code = savedCode(context) ?: return null
        return db.collection("families").document(code).collection("members")
            .addSnapshotListener { snapshot, error ->
                if (error != null) Log.w("Mogar", "family listener error", error)
                if (error?.refused == true) checkStillIn(context)
                if (snapshot == null || savedCode(context) != code) return@addSnapshotListener
                Log.d("Mogar", "family update: " + snapshot.documents.joinToString {
                    "${it.getString("name")}=${it.getBoolean("sharing")}@${it.getTimestamp("updatedAt")?.toDate()}"
                })
                clearExpired(snapshot.documents)
                val members = snapshot.documents.map { doc ->
                    Member(
                        uid = doc.id,
                        name = doc.getString("name") ?: "?",
                        lat = doc.getDouble("lat"),
                        lng = doc.getDouble("lng"),
                        battery = doc.getLong("battery")?.toInt(),
                        updatedAtMillis = doc.getTimestamp("updatedAt")?.toDate()?.time,
                        sharing = doc.getBoolean("sharing") ?: true,
                        diag = (doc.get("diag") as? Map<*, *>)?.mapKeys { it.key.toString() },
                        photo = doc.getBlob("photo")?.toBytes(),
                        phone = doc.getString("phone"),
                        joinedAtMillis = doc.getTimestamp("joinedAt")?.toDate()?.time,
                        personId = doc.getString("personId"),
                        pairedAtMillis = doc.getTimestamp("pairedAt")?.toDate()?.time,
                        sharingLabel = doc.getString("sharingLabel")?.trim()?.ifBlank { null },
                        trail = Trail.decode(doc.getString("trail"), doc.getString("trailOffs")),
                    )
                }
                if (!snapshot.metadata.isFromCache) {
                    val myUid = FirebaseAuth.getInstance().currentUser?.uid
                    if (members.none { it.uid == myUid }) checkStillIn(context)
                    JoinNotices.onMembers(context, members, myUid)
                }
                onChange(members)
            }
    }

    // Deletes the records of other members that have gone past Expiry.EXPIRE_DAYS (see Expiry).
    // The rules make the real decision by the server's clock, so a phone with a wrong clock only
    // tries too early, is refused and logs it, or leaves the clearing to someone else. Each record is
    // tried once per run of the app, not on every snapshot.
    private val triedClearing = mutableSetOf<String>()

    private fun clearExpired(docs: List<DocumentSnapshot>) {
        val me = FirebaseAuth.getInstance().currentUser?.uid ?: return
        val now = System.currentTimeMillis()
        for (doc in docs) {
            if (doc.id == me || doc.id in triedClearing) continue
            if (!Expiry.isExpired(doc.getTimestamp(Expiry.SEEN_AT)?.toDate()?.time, now)) continue
            triedClearing += doc.id
            doc.reference.delete()
                .addOnSuccessListener { Log.i("Mogar", "cleared an expired member record (${doc.getString("name")})") }
                .addOnFailureListener { Log.w("Mogar", "could not clear an expired member record", it) }
        }
    }

    // Generates a one-time code that links another phone to this one's person. Replaces any code
    // this phone already issued, so only one of its codes is ever live. If this phone has no
    // personId yet (it has never been paired before), mints a fresh one -- not this phone's own
    // uid, so the group outlives whichever phone paired first.
    suspend fun generatePairCode(context: Context): String {
        val code = savedCode(context) ?: error(context.getString(R.string.not_in_family))
        val uid = myId()
        val memberRef = db.collection("families").document(code).collection("members").document(uid)
        val mine = memberRef.get().await()
        val personId = mine.getString("personId") ?: run {
            val fresh = UUID.randomUUID().toString()
            memberRef.stampSet(mapOf("personId" to fresh)).await()
            fresh
        }
        cachePairing(context, personId, child = mine.contains("pairedAt"))
        db.collection("pairs").whereEqualTo("createdByUid", uid).get().await().documents.forEach {
            runCatching { it.reference.delete().await() }
        }
        repeat(5) {
            val candidate = randomCode()
            val ref = db.collection("pairs").document(candidate)
            if (!ref.get().await().exists()) {
                ref.set(mapOf(
                    "personId" to personId,
                    "familyCode" to code,
                    "createdByUid" to uid,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "consumedAt" to null,
                    "consumedByUid" to null,
                )).await()
                return candidate
            }
        }
        error(context.getString(R.string.no_free_pair_code))
    }

    // Redeems a pairing code. A phone with no family yet joins the code's family and links in one
    // step, with no name to ask for -- a paired row never shows one. A phone already in a family
    // just links; if it's in a different family than the code, that's refused, pairing only makes
    // sense inside one family. The code is claimed before anything else writes, so a second phone
    // racing the same code loses here rather than after it has already joined or linked. For a phone
    // joining, the claim and its new record are one write: that is what lets it in without the family's
    // code once that has been changed (pairedIn in firestore.rules).
    suspend fun redeemPairCode(context: Context, typedCode: String) {
        // Signed in before anything is read: a phone that has never been in a family is not yet, and was
        // refused the pairing code itself (found 2026-12-24).
        val uid = myId()
        val code = typedCode.trim().uppercase()
        val ref = db.collection("pairs").document(code)
        val snapshot = ref.get().await()
        if (!snapshot.exists()) error(context.getString(R.string.pair_code_invalid))
        val personId = snapshot.getString("personId")!!
        val familyCode = snapshot.getString("familyCode")!!
        val myFamilyCode = savedCode(context)
        if (myFamilyCode != null && myFamilyCode != familyCode) error(context.getString(R.string.pair_code_other_family))
        if (snapshot.get("consumedAt") != null) error(context.getString(R.string.pair_code_used))
        val claim = mapOf("consumedAt" to FieldValue.serverTimestamp(), "consumedByUid" to uid)
        val memberRef = db.collection("families").document(familyCode).collection("members").document(uid)
        if (myFamilyCode == null) {
            val family = db.collection("families").document(familyCode).get().await()
            val joining = stamp(mapOf(
                "name" to "",
                "sharing" to true,
                "joinedAt" to FieldValue.serverTimestamp(),
                "personId" to personId,
                "pairedAt" to FieldValue.serverTimestamp(),
                "joinPair" to code,
            ))
            try {
                // A transaction for the same reason as in changeCode.
                db.runTransaction { join ->
                    if (join.get(ref).getString("consumedByUid") != uid) join.update(ref, claim).set(memberRef, joining)
                    null
                }.await()
            } catch (e: FirebaseFirestoreException) {
                // Used a moment ago by another phone, or made by one that has left the family since.
                if (!e.refused) throw e
                error(context.getString(R.string.pair_code_invalid))
            }
            save(context, "", familyCode, family.getString("name"), null)
        } else {
            runCatching { ref.update(claim).await() }.onFailure { error(context.getString(R.string.pair_code_used)) }
            memberRef.stampSet(mapOf("personId" to personId, "pairedAt" to FieldValue.serverTimestamp())).await()
        }
        cachePairing(context, personId, child = true)
    }

    // Unlinks this phone from its pairing group. A phone can only ever write its own member doc
    // (firestore.rules), so it can't also clear a lone partner left behind -- that partner's
    // personId sits there unused, harmlessly: childCount is computed live from who currently
    // shares a personId, not from a stored flag, so a solo leftover already renders as a plain
    // row, and generatePairCode reusing that same personId on a future pairing is correct anyway.
    suspend fun unpair(context: Context) {
        val code = savedCode(context) ?: return
        val uid = myId()
        val membersCol = db.collection("families").document(code).collection("members")
        if (membersCol.document(uid).get().await().getString("personId") == null) return
        membersCol.document(uid).stampUpdate(
            mapOf("personId" to FieldValue.delete(), "pairedAt" to FieldValue.delete())
        ).await()
        cachePairing(context, null, child = false)
    }
}

// Lets the code wait for a Firebase call to finish instead of nesting callbacks.
suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { cont.resume(it) }
    addOnFailureListener { cont.resumeWithException(it) }
}
