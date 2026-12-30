package io.github.menadion.magus

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.location.Location
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Source
import kotlinx.coroutines.withTimeout
import java.util.Locale
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

// The 12 solid-white vector icons M picked (1A, 2026-12-30). Keys are saved in Firestore.
enum class PlaceIcon(val key: String, val labelRes: Int) {
    HOME("home", R.string.place_icon_home),
    WORK("work", R.string.place_icon_work),
    SCHOOL("school", R.string.place_icon_school),
    SHOP("shop", R.string.place_icon_shop),
    TRANSIT("transit", R.string.place_icon_transit),
    FOOD("food", R.string.place_icon_food),
    CHURCH("church", R.string.place_icon_church),
    STAR("star", R.string.place_icon_star),
    MEDICAL("medical", R.string.place_icon_clinic),
    FLIGHT("flight", R.string.place_icon_airport),
    PARK("park", R.string.place_icon_park),
    HEART("heart", R.string.place_icon_family);

    companion object {
        fun fromKey(key: String?): PlaceIcon = entries.firstOrNull { it.key == key } ?: HOME
    }
}

// The 8 dark-rich swatches M picked (2A, 2026-12-30). All keep >= 4.5:1 contrast with white.
enum class PlaceSwatch(val hex: String, val argb: Int, val labelRes: Int) {
    SLATE("#1F2430", 0xFF1F2430.toInt(), R.string.place_color_slate),
    COBALT("#2448A8", 0xFF2448A8.toInt(), R.string.place_color_cobalt),
    FOREST("#1E6B3B", 0xFF1E6B3B.toInt(), R.string.place_color_forest),
    RUST("#B8431E", 0xFFB8431E.toInt(), R.string.place_color_rust),
    BERRY("#A61E4D", 0xFFA61E4D.toInt(), R.string.place_color_berry),
    PLUM("#6B3FA0", 0xFF6B3FA0.toInt(), R.string.place_color_plum),
    TEAL("#0F6E66", 0xFF0F6E66.toInt(), R.string.place_color_teal),
    OCHRE("#8A5A00", 0xFF8A5A00.toInt(), R.string.place_color_ochre);

    companion object {
        fun fromHex(hex: String?): PlaceSwatch =
            entries.firstOrNull { it.hex.equals(hex, ignoreCase = true) } ?: SLATE
    }
}

data class FamilyPlace(
    val id: String,
    val name: String,
    val lat: Double,
    val lng: Double,
    val radiusMeters: Int,
    val iconKey: String,
    val colorHex: String,
    val notify: Boolean,
    val createdByUid: String,
    val createdByPersonId: String? = null,
    val createdByName: String? = null,
) {
    val icon: PlaceIcon get() = PlaceIcon.fromKey(iconKey)
    val swatch: PlaceSwatch get() = PlaceSwatch.fromHex(colorHex)

    // True when this phone owns the place directly, or shares the maker's paired personId (6A).
    fun isMine(myUid: String?, myPersonId: String?, members: List<Member> = emptyList()): Boolean {
        if (myUid != null && createdByUid == myUid) return true
        if (myPersonId != null) {
            if (createdByPersonId == myPersonId) return true
            if (members.firstOrNull { it.uid == createdByUid }?.personId == myPersonId) return true
        }
        return false
    }

    // Null when this place is mine (caller shows "Added by you").
    fun makerName(members: List<Member>, myUid: String?, myPersonId: String?): String? {
        if (isMine(myUid, myPersonId, members)) return null
        val byUid = members.firstOrNull { it.uid == createdByUid && it.name.isNotBlank() }?.name
        if (byUid != null) return byUid
        val person = createdByPersonId ?: members.firstOrNull { it.uid == createdByUid }?.personId
        if (person != null) {
            val partner = members.firstOrNull { it.personId == person && it.name.isNotBlank() }?.name
            if (partner != null) return partner
        }
        return createdByName?.trim()?.ifBlank { null }
    }
}

// Tracks arrivals on the current user's own notify-enabled places (2A, 3A, 4A, 6A, 8A).
// Pure Kotlin so every boundary and pairing rule is unit-testable without a phone or Firebase.
class PlaceArrivalTracker {
    data class Arrival(
        val placeId: String,
        val placeName: String,
        val personKey: String,
        val memberUid: String,
        val memberName: String,
    )

    private val seededPlaces = mutableSetOf<String>()
    private val inside = mutableMapOf<String, MutableSet<String>>()

    fun update(
        places: List<FamilyPlace>,
        allMembers: List<Member>,
        myUid: String?,
        myPersonId: String?,
        now: Long,
    ): List<Arrival> {
        if (myUid == null || allMembers.none { it.uid == myUid }) return emptyList()

        val watched = places.filter { it.notify && it.isMine(myUid, myPersonId, allMembers) }
        val watchedIds = watched.map { it.id }.toSet()
        seededPlaces.retainAll(watchedIds)
        inside.keys.retainAll(watchedIds)
        if (watched.isEmpty()) return emptyList()

        // Fold paired phones into one profile and exclude self + own paired phone (6A).
        val others = profileMembers(allMembers.filter { it.uid != myUid }, myPersonId, now)
        val presentKeys = others.map { it.personId ?: it.uid }.toSet()
        inside.values.forEach { it.retainAll(presentKeys) }

        val arrivals = mutableListOf<Arrival>()
        for (place in watched) {
            val set = inside.getOrPut(place.id) { mutableSetOf() }
            val firstSee = seededPlaces.add(place.id)
            for (member in others) {
                val key = member.personId ?: member.uid
                val lat = member.lat
                val lng = member.lng
                if (lat == null || lng == null || member.dotState(now) != "active") {
                    if (firstSee && lat != null && lng != null &&
                        Places.distanceMeters(place.lat, place.lng, lat, lng) <= place.radiusMeters
                    ) {
                        set += key
                    }
                    continue
                }
                val dist = Places.distanceMeters(place.lat, place.lng, lat, lng)
                if (firstSee) {
                    if (dist <= place.radiusMeters) set += key
                } else if (key in set) {
                    if (dist > place.radiusMeters + Places.EXIT_BUFFER_METERS) set -= key
                } else if (dist <= place.radiusMeters) {
                    set += key
                    arrivals += Arrival(
                        placeId = place.id,
                        placeName = place.name,
                        personKey = key,
                        memberUid = member.uid,
                        memberName = member.name.ifBlank { "?" },
                    )
                }
            }
        }
        return arrivals
    }

    fun reset() {
        seededPlaces.clear()
        inside.clear()
    }
}

// Detects when this phone crosses into any notify-enabled family place so ShareService can send
// one immediate location upload (~15 s instead of waiting up to 5 min) with cooldown guard (8A).
class RingEntryDetector {
    private val seededPlaces = mutableSetOf<String>()
    private val inside = mutableSetOf<String>()
    private var lastTriggeredAtMs: Long? = null

    fun onLocation(
        places: List<FamilyPlace>,
        placesLoaded: Boolean,
        lat: Double,
        lng: Double,
        nowElapsedMs: Long,
    ): Boolean {
        if (!placesLoaded) return false
        val active = places.filter { it.notify }
        val activeIds = active.map { it.id }.toSet()
        seededPlaces.retainAll(activeIds)
        inside.retainAll(activeIds)

        var enteredAny = false
        for (place in active) {
            val dist = Places.distanceMeters(place.lat, place.lng, lat, lng)
            val firstSee = seededPlaces.add(place.id)
            if (firstSee) {
                if (dist <= place.radiusMeters) inside += place.id
            } else if (place.id in inside) {
                if (dist > place.radiusMeters + Places.EXIT_BUFFER_METERS) inside -= place.id
            } else if (dist <= place.radiusMeters) {
                inside += place.id
                enteredAny = true
            }
        }
        if (!enteredAny) return false
        val last = lastTriggeredAtMs
        if (last != null && nowElapsedMs - last < Places.RING_UPLOAD_COOLDOWN_MS) return false
        lastTriggeredAtMs = nowElapsedMs
        return true
    }

    fun reset() {
        seededPlaces.clear()
        inside.clear()
        lastTriggeredAtMs = null
    }
}

object Places {
    const val NAME_MAX = 20
    const val RADIUS_MIN = 50
    const val RADIUS_MAX = 500
    const val RADIUS_DEFAULT = 100
    const val EXIT_BUFFER_METERS = 25.0
    const val RING_UPLOAD_COOLDOWN_MS = 30_000L
    private const val EARTH_RADIUS_METERS = 6_371_000.0
    private const val WORLD_DP = 512.0
    private const val EQUATOR_M = 40_075_016.686

    // Assigns each (uid, lat, lng) spot to the nearest place whose radius contains it (with the 25 m
    // exit buffer for anyone already inside on the previous pass, so GPS wobble never flickers).
    // Returns placeId -> list of occupant uids. Caller omits selectedUid so a picked person pops out.
    fun occupants(
        places: List<FamilyPlace>,
        peopleSpots: List<Triple<String, Double, Double>>,
        insideBefore: Map<String, Set<String>> = emptyMap(),
    ): Map<String, List<String>> {
        if (places.isEmpty() || peopleSpots.isEmpty()) return emptyMap()
        val result = LinkedHashMap<String, MutableList<String>>()
        for ((uid, lat, lng) in peopleSpots) {
            var bestPlaceId: String? = null
            var bestDist = Double.MAX_VALUE
            for (place in places) {
                val dist = distanceMeters(place.lat, place.lng, lat, lng)
                val wasInside = insideBefore[place.id]?.contains(uid) == true
                val limit = place.radiusMeters + if (wasInside) EXIT_BUFFER_METERS else 0.0
                if (dist <= limit && dist < bestDist) {
                    bestDist = dist
                    bestPlaceId = place.id
                }
            }
            if (bestPlaceId != null) {
                result.getOrPut(bestPlaceId) { mutableListOf() } += uid
            }
        }
        return result
    }

    // Zoom where the reach ring diameter occupies ~48% of the visible map gap.
    fun idealZoomForRadius(radiusMeters: Int, lat: Double, visibleSpanDp: Float): Double {
        val metresPerDp = (radiusMeters * 2.0) / (maxOf(160f, visibleSpanDp) * 0.48)
        val z = ln(EQUATOR_M * cos(lat * PI / 180.0) / WORLD_DP / metresPerDp) / ln(2.0)
        return z.coerceIn(12.5, 17.5)
    }

    // Returns a new zoom only when the ring gets too close to the edges (>78%) or too tiny (<20%),
    // so dragging the slider keeps streets steady while resizing and smoothly re-frames at extremes.
    fun adjustedZoomForRadius(currentZoom: Double, radiusMeters: Int, lat: Double, visibleSpanDp: Float): Double? {
        val span = maxOf(160f, visibleSpanDp)
        val metresPerDpNow = EQUATOR_M * cos(lat * PI / 180.0) / WORLD_DP / 2.0.pow(currentZoom)
        val diameterDp = (radiusMeters * 2.0) / metresPerDpNow
        return if (diameterDp > span * 0.78 || diameterDp < span * 0.20) {
            idealZoomForRadius(radiusMeters, lat, span)
        } else null
    }

    private val db get() = FirebaseFirestore.getInstance()
    private fun placesCol(code: String) = db.collection("families").document(code).collection("places")
    private fun memberRef(code: String, uid: String) = db.collection("families").document(code).collection("members").document(uid)

    fun cleanName(raw: String): String =
        raw.replace(Regex("\\s+"), " ").trim().take(NAME_MAX)

    fun clampRadius(meters: Int): Int = meters.coerceIn(RADIUS_MIN, RADIUS_MAX)

    fun distanceMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val dLat = (lat2 - lat1) * PI / 180.0
        val dLng = (lng2 - lng1) * PI / 180.0
        val rLat1 = lat1 * PI / 180.0
        val rLat2 = lat2 * PI / 180.0
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(rLat1) * cos(rLat2) * sin(dLng / 2) * sin(dLng / 2)
        val c = 2 * atan2(sqrt(a), sqrt((1.0 - a).coerceAtLeast(0.0)))
        return EARTH_RADIUS_METERS * c
    }

    // Closed geodesic circle ring as (lng, lat) pairs for MapLibre Polygon GeoJSON.
    fun circleRing(lat: Double, lng: Double, radiusMeters: Double, steps: Int = 48): List<Pair<Double, Double>> {
        val angDist = radiusMeters / EARTH_RADIUS_METERS
        val lat1 = lat * PI / 180.0
        val lng1 = lng * PI / 180.0
        val sinLat1 = sin(lat1)
        val cosLat1 = cos(lat1)
        val points = ArrayList<Pair<Double, Double>>(steps + 1)
        for (i in 0 until steps) {
            val bearing = 2.0 * PI * i / steps
            val sinLat2 = (sinLat1 * cos(angDist) + cosLat1 * sin(angDist) * cos(bearing)).coerceIn(-1.0, 1.0)
            val lat2 = asin(sinLat2)
            val lng2 = lng1 + atan2(
                sin(bearing) * sin(angDist) * cosLat1,
                cos(angDist) - sinLat1 * sinLat2,
            )
            val wrappedLng = (((lng2 * 180.0 / PI) + 540.0) % 360.0) - 180.0
            points += wrappedLng to (lat2 * 180.0 / PI)
        }
        points += points.first()
        return points
    }

    fun listen(context: Context, onChange: (List<FamilyPlace>) -> Unit): ListenerRegistration? {
        val code = Family.savedCode(context) ?: return null
        return placesCol(code).addSnapshotListener { snapshot, error ->
            if (error != null) Log.w("Mogar", "places listener error", error)
            if (snapshot == null || Family.savedCode(context) != code) return@addSnapshotListener
            val list = snapshot.documents.mapNotNull { doc ->
                val name = doc.getString("name")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val lat = doc.getDouble("lat") ?: return@mapNotNull null
                val lng = doc.getDouble("lng") ?: return@mapNotNull null
                val radius = clampRadius((doc.getLong("radiusMeters") ?: RADIUS_DEFAULT.toLong()).toInt())
                FamilyPlace(
                    id = doc.id,
                    name = name,
                    lat = lat,
                    lng = lng,
                    radiusMeters = radius,
                    iconKey = doc.getString("icon") ?: PlaceIcon.HOME.key,
                    colorHex = doc.getString("color") ?: PlaceSwatch.SLATE.hex,
                    notify = doc.getBoolean("notify") ?: false,
                    createdByUid = doc.getString("createdByUid") ?: return@mapNotNull null,
                    createdByPersonId = doc.getString("createdByPersonId"),
                    createdByName = doc.getString("createdByName"),
                )
            }.sortedBy { it.name.lowercase(Locale.ROOT) }
            PlaceArrivalNotifier.onPlaces(context, list, fromServer = !snapshot.metadata.isFromCache)
            onChange(list)
        }
    }

    suspend fun save(
        context: Context,
        id: String?,
        name: String,
        lat: Double,
        lng: Double,
        radiusMeters: Int,
        iconKey: String,
        colorHex: String,
        notify: Boolean,
    ): String {
        val code = Family.savedCode(context) ?: error(context.getString(R.string.not_in_family))
        val uid = Family.myId()
        val cleaned = cleanName(name)
        require(cleaned.isNotEmpty()) { "Place name cannot be empty" }
        val clampedRadius = clampRadius(radiusMeters).toLong()
        val safeIcon = PlaceIcon.fromKey(iconKey).key
        val safeColor = PlaceSwatch.fromHex(colorHex).hex
        val docRef = if (id == null) placesCol(code).document() else placesCol(code).document(id)
        val meRef = memberRef(code, uid)

        withTimeout(Family.ANSWER_WITHIN_MS) {
            db.runTransaction { tx ->
                val meDoc = tx.get(meRef)
                val myPersonId = meDoc.getString("personId")
                val myName = meDoc.getString("name")?.takeIf { it.isNotBlank() } ?: Family.savedName(context) ?: ""
                if (id == null) {
                    val data = mutableMapOf<String, Any?>(
                        "name" to cleaned,
                        "lat" to lat,
                        "lng" to lng,
                        "radiusMeters" to clampedRadius,
                        "icon" to safeIcon,
                        "color" to safeColor,
                        "notify" to notify,
                        "createdByUid" to uid,
                        "createdByPersonId" to myPersonId,
                        "createdByName" to myName,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                    tx.set(docRef, data)
                } else {
                    val updates = mutableMapOf<String, Any?>(
                        "name" to cleaned,
                        "lat" to lat,
                        "lng" to lng,
                        "radiusMeters" to clampedRadius,
                        "icon" to safeIcon,
                        "color" to safeColor,
                        "notify" to notify,
                        "createdByPersonId" to myPersonId,
                        "createdByName" to myName,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                    tx.update(docRef, updates)
                }
                null
            }.await()
        }
        return docRef.id
    }

    suspend fun delete(context: Context, placeId: String) {
        val code = Family.savedCode(context) ?: error(context.getString(R.string.not_in_family))
        val docRef = placesCol(code).document(placeId)
        withTimeout(Family.ANSWER_WITHIN_MS) {
            db.runTransaction { tx ->
                tx.delete(docRef)
                null
            }.await()
        }
    }

    // Called inside Family.leave() BEFORE deleting my member record: transfers pins to a remaining
    // paired phone (6A), or deletes them when leaving alone (5A). Deletes all pins if deleting the family.
    suspend fun onLeavingFamily(
        code: String,
        myUid: String,
        remainingMembers: List<Pair<String, String?>>,
        deletingWholeFamily: Boolean,
    ) {
        val col = placesCol(code)
        val snap = col.get(Source.SERVER).await()
        if (snap.isEmpty) return

        if (deletingWholeFamily) {
            val batch = db.batch()
            snap.documents.forEach { batch.delete(it.reference) }
            batch.commit().await()
            return
        }

        val myDoc = memberRef(code, myUid).get(Source.SERVER).await()
        val myPersonId = myDoc.getString("personId")
        val partnerUid = if (myPersonId == null) null else remainingMembers.firstOrNull { it.second == myPersonId }?.first

        val batch = db.batch()
        var touched = 0
        for (doc in snap.documents) {
            val ownerUid = doc.getString("createdByUid")
            val ownerPerson = doc.getString("createdByPersonId")
            val owns = ownerUid == myUid || (myPersonId != null && ownerPerson == myPersonId)
            if (!owns) continue
            if (partnerUid != null) {
                if (ownerUid == myUid) {
                    batch.update(doc.reference, mapOf("createdByUid" to partnerUid, "updatedAt" to FieldValue.serverTimestamp()))
                    touched++
                }
            } else {
                batch.delete(doc.reference)
                touched++
            }
        }
        if (touched > 0) batch.commit().await()
    }

    // Called right after Family.changeCode(removing = ...) removes member(s) (5A).
    suspend fun onRemovedMembers(
        code: String,
        removedUids: List<String>,
        remainingPersonIds: Set<String>,
    ) {
        if (removedUids.isEmpty()) return
        val gone = removedUids.toSet()
        val snap = placesCol(code).get(Source.SERVER).await()
        val batch = db.batch()
        var touched = 0
        for (doc in snap.documents) {
            val ownerUid = doc.getString("createdByUid")
            val ownerPerson = doc.getString("createdByPersonId")
            if (ownerUid in gone && (ownerPerson == null || ownerPerson !in remainingPersonIds)) {
                batch.delete(doc.reference)
                touched++
            }
        }
        if (touched > 0) batch.commit().await()
    }

    private val triedOrphans = mutableSetOf<String>()

    // Cleans up leftover pins whose maker disappeared without tapping Leave (e.g. 14-day expiry),
    // or claims them onto this phone if this phone is the maker's remaining paired partner (6A).
    fun syncOrphans(code: String, places: List<FamilyPlace>, members: List<Member>, myUid: String?) {
        val memberUids = members.map { it.uid }.toSet()
        val myPersonId = if (myUid == null) null else members.firstOrNull { it.uid == myUid }?.personId
        for (place in places) {
            if (place.createdByUid in memberUids) continue
            val key = "$code/${place.id}/${place.createdByUid}"
            if (!triedOrphans.add(key)) continue
            val ref = placesCol(code).document(place.id)
            if (myUid != null && myPersonId != null && place.createdByPersonId == myPersonId) {
                ref.update(mapOf("createdByUid" to myUid, "updatedAt" to FieldValue.serverTimestamp()))
                    .addOnSuccessListener { Log.i("Mogar", "claimed place ${place.name} onto remaining paired phone") }
                    .addOnFailureListener { triedOrphans -= key; Log.w("Mogar", "could not claim place ${place.name}", it) }
            } else if (place.createdByPersonId == null || members.none { it.personId == place.createdByPersonId }) {
                ref.delete()
                    .addOnSuccessListener { Log.i("Mogar", "cleared orphan place ${place.name}") }
                    .addOnFailureListener { triedOrphans -= key; Log.w("Mogar", "could not clear orphan place ${place.name}", it) }
            }
        }
    }
}

object PlaceArrivalNotifier {
    const val CHANNEL_ID = "place-arrivals"
    private const val NOTIFICATION_ID = 6

    // Map banner fallback when OS notifications are off and the map screen is open.
    var onMap by mutableStateOf<String?>(null)

    private val lock = Any()
    private val tracker = PlaceArrivalTracker()
    private val ringDetector = RingEntryDetector()
    private var latestMembers: List<Member> = emptyList()
    private var membersLoaded = false
    private var latestPlaces: List<FamilyPlace> = emptyList()
    private var placesLoaded = false

    fun onMembers(context: Context, members: List<Member>, fromServer: Boolean) {
        if (!fromServer) return
        val arrivals = synchronized(lock) {
            latestMembers = members
            membersLoaded = true
            evaluateLocked()
        }
        if (arrivals.isNotEmpty()) post(context, arrivals)
    }

    fun onPlaces(context: Context, places: List<FamilyPlace>, fromServer: Boolean) {
        if (!fromServer) return
        val arrivals = synchronized(lock) {
            latestPlaces = places
            placesLoaded = true
            evaluateLocked()
        }
        if (arrivals.isNotEmpty()) post(context, arrivals)
    }

    private fun evaluateLocked(): List<PlaceArrivalTracker.Arrival> {
        if (!membersLoaded || !placesLoaded) return emptyList()
        val myUid = FirebaseAuth.getInstance().currentUser?.uid ?: return emptyList()
        val myPersonId = latestMembers.firstOrNull { it.uid == myUid }?.personId
        return tracker.update(latestPlaces, latestMembers, myUid, myPersonId, System.currentTimeMillis())
    }

    fun shouldSendImmediateOnRingEntry(location: Location): Boolean = synchronized(lock) {
        ringDetector.onLocation(
            places = latestPlaces,
            placesLoaded = placesLoaded,
            lat = location.latitude,
            lng = location.longitude,
            nowElapsedMs = SystemClock.elapsedRealtime(),
        )
    }

    private fun post(context: Context, arrivals: List<PlaceArrivalTracker.Arrival>) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) {
            if (FamilySharingNotifier.isScreenOpen) {
                onMap = arrivals.joinToString("\n") {
                    context.getString(R.string.place_arrived_title, it.memberName, it.placeName)
                }
            }
            return
        }
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.channel_place_arrivals),
                NotificationManager.IMPORTANCE_DEFAULT,
            )
        )
        for (arrival in arrivals) {
            val tapIntent = Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(FocusMember.EXTRA_FOCUS_UID, arrival.memberUid)
            val requestCode = 100 + ((arrival.placeId + ":" + arrival.personKey).hashCode() and 0x3FFFFFFF)
            val tag = "place:${arrival.placeId}:${arrival.personKey}"
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setContentTitle(context.getString(R.string.place_arrived_title, arrival.memberName, arrival.placeName))
                .setContentText(context.getString(R.string.place_arrived_body))
                .setContentIntent(
                    PendingIntent.getActivity(
                        context,
                        requestCode,
                        tapIntent,
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    )
                )
                .setAutoCancel(true)
                .build()
            manager.notify(tag, NOTIFICATION_ID, notification)
        }
    }

    fun clear(context: Context) {
        synchronized(lock) {
            tracker.reset()
            ringDetector.reset()
            latestMembers = emptyList()
            membersLoaded = false
            latestPlaces = emptyList()
            placesLoaded = false
        }
        onMap = null
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.activeNotifications
            .filter { it.id == NOTIFICATION_ID }
            .forEach { manager.cancel(it.tag, it.id) }
    }
}
