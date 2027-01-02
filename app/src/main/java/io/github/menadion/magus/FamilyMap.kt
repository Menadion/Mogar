package io.github.menadion.magus

import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import android.Manifest
import android.app.Activity
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.RectF
import android.location.Location
import android.os.Looper
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.setValue
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.google.android.gms.common.api.ResolvableApiException
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.LocationSettingsRequest
import com.google.android.gms.location.Priority
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.log2
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.LocationComponentOptions
import org.maplibre.android.location.OnLocationCameraTransitionListener
import org.maplibre.android.location.engine.LocationEngineCallback
import org.maplibre.android.location.engine.LocationEngineResult
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.location.modes.RenderMode
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression.eq
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.interpolate
import org.maplibre.android.style.expressions.Expression.lineProgress
import org.maplibre.android.style.expressions.Expression.linear
import org.maplibre.android.style.expressions.Expression.literal
import org.maplibre.android.style.expressions.Expression.rgba
import org.maplibre.android.style.expressions.Expression.stop
import org.maplibre.android.style.expressions.Expression.switchCase
import org.maplibre.android.style.expressions.Expression.toColor
import org.maplibre.android.style.layers.Property.ICON_ANCHOR_CENTER
import org.maplibre.android.style.layers.Property.LINE_CAP_BUTT
import org.maplibre.android.style.layers.Property.LINE_CAP_ROUND
import org.maplibre.android.style.layers.Property.LINE_JOIN_ROUND
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleOpacity
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeOpacity
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.fillColor
import org.maplibre.android.style.layers.PropertyFactory.fillOpacity
import org.maplibre.android.style.layers.PropertyFactory.iconAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.iconAnchor
import org.maplibre.android.style.layers.PropertyFactory.iconIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.iconImage
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineDasharray
import org.maplibre.android.style.layers.PropertyFactory.lineGradient
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.PropertyFactory.rasterOpacity
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonOptions
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.RasterSource
import org.maplibre.android.style.sources.TileSet
import org.maplibre.android.style.sources.VectorSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon

// OpenFreeMap: free map tiles, no key. Swapping to an offline file later changes only this line.
internal const val MAP_STYLE ="https://tiles.openfreemap.org/styles/liberty"

// How long the map may stay blank before the screen offers a reason. See the LaunchedEffect in
// FamilyMap: this never ends the wait, it only explains one that is already happening.
private const val MAP_SLOW_AFTER_MS = 10_000L

// Roughly the middle of the Philippines, zoomed out to show the whole country.
internal val PHILIPPINES = LatLng(12.3, 122.5)

// While the app is open, my location goes up at most this often.
private const val SEND_EVERY_MS = 60_000L

private const val FAMILY_SOURCE = "family"
private const val ME_SOURCE = "me"
private const val PLACES_ZONE_SOURCE = "places-zones"
private const val PLACES_ZONE_FILL_LAYER = "places-zone-fill"
private const val PLACES_ZONE_LINE_LAYER = "places-zone-line"
private const val PLACES_SOURCE = "places"
private const val PLACES_PINS_LAYER = "places-pins"
private const val TRAIL_SOURCE = "trail"
private const val TRAIL_OLDER_SOURCE = "trail-older"
private const val TRAIL_START_SOURCE = "trail-start"
private const val TRAIL_OLDER_CASING_LAYER = "trail-older-casing"
private const val TRAIL_OLDER_SOLID_LAYER = "trail-older-solid"
private const val TRAIL_CASING_LAYER = "trail-casing"
private const val TRAIL_SOLID_LAYER = "trail-solid"
private const val TRAIL_DASHED_LAYER = "trail-dashed"
private const val TRAIL_START_LAYER = "trail-start-dot"
private const val RAIN_SOURCE = "rain"
private const val RAIN_LAYER = "rain-tiles"
private const val SATELLITE_SOURCE = "rain-satellite"
private const val SATELLITE_LAYER = "rain-satellite-tiles"
private const val COAST_LAYER = "rain-coastline"
private const val METEOSAT_SOURCE = "rain-meteosat"
private const val METEOSAT_LAYER = "rain-meteosat-tiles"
private const val EUMETSAT_RAIN_SOURCE = "rain-eumetsat"
private const val EUMETSAT_RAIN_LAYER = "rain-eumetsat-tiles"

// Where the satellite is slid into the style. Liberty's first SymbolLayer is road_one_way_arrow,
// not a place name, so anchoring on "the first label" left one-way arrows floating on the cloud and
// buried the borders. boundary_3 is the lowest of the three boundary layers and sits directly under
// the real labels, so one anchor puts borders and every label above the weather and leaves roads,
// bridges and buildings under it, which is the right side of the line for each.
private const val BOUNDARY_ANCHOR = "boundary_3"

// The source layer the coastline is traced from. Liberty has no coastline layer at all -- the coast
// is only where the water fill stops -- and the boundary layers all filter out maritime edges, so an
// archipelago gets no outline from them. Drawing the water polygons as a line is what puts the
// country's shape back on top of the cloud.
private const val WATER_SOURCE_LAYER = "water"

// Above this zoom the satellite is a stretched smear over somebody's street, and the radar is the
// only one of the two still saying anything useful, so it comes off and the plain map returns.
private const val SATELLITE_HIDE_ABOVE = 10.0f

// Where the camera goes when weather is switched on from closer in (M, 2026-11-23): one level under
// the point where the satellite hides, so the picture is on screen and not at its most stretched.
private const val WEATHER_ZOOM = 9.0

// Two dots touch when their centres are this close, in dp: one dot's width.
private const val DOT_TOUCH_DP = 38f

// Flying to a person zooms in one level from wherever the map is, but never less than this.
private const val STREET_ZOOM = 15.0

// How far from a dot a tap still counts, so small dots are easy to hit.
private const val TAP_REACH_DP = 24f

@Composable
fun FamilyMap(
    members: List<Member>,
    membersLoaded: Boolean,
    places: List<FamilyPlace>,
    selectedPlaceId: String?,
    draftPlace: FamilyPlace?,
    editorOpenTick: Int,
    onMoveDraftPlace: (LatLng) -> Unit,
    onPlaceOccupantsChanged: (Map<String, Int>) -> Unit,
    colors: Map<String, Int>, // each member's own colour, from PersonColors
    onProjected: (List<MapSpot>) -> Unit, // where each dot sits on screen, after every camera move
    me: Member?,
    now: Long,
    sharing: Boolean,
    selectedUid: String?,
    paddingTop: Int,
    paddingBottom: () -> Int, // read when the camera moves, so a panel that just opened counts
    fitRequest: Int, // goes up by one each time Show everyone is tapped
    cardDismissed: Int, // goes up by one each time a member card is closed via X or Back
    weatherZoomAsk: Int, // goes up by one each time weather is switched on
    locationAsk: Int, // goes up by one each time the sharing pill asks the phone again
    onLocationSettled: (allowed: Boolean) -> Unit, // true when this phone will report a position
    onDotTapped: (String?) -> Unit,
    onPlaceTapped: (String?) -> Unit,
    onLongPressPlace: (LatLng) -> Unit,
    people: List<Person>, // everyone including me, for the avatars in a group's bubble
    onGroupPick: (String) -> Unit, // an avatar in the bubble was tapped
    onZoomedIn: () -> Unit, // the camera was sent in on a group, so Show everyone belongs on screen
    onRested: (LatLng) -> Unit, // where the camera stopped, for the group radius window's fallback
    onCrosshairReaderReady: (() -> LatLng) -> Unit, // exact coordinate under PlaceCrosshairOverlay
    onNotice: (String) -> Unit, // a line for the band across the map, same one the sharing switch uses
    edgeMarkers: @Composable (openGroup: (MapSpot) -> Unit) -> Unit, // drawn over the map and under a group's bubble
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentOnDotTapped by rememberUpdatedState(onDotTapped)
    val currentOnPlaceTapped by rememberUpdatedState(onPlaceTapped)
    val currentOnLongPressPlace by rememberUpdatedState(onLongPressPlace)
    val currentDraftPlace by rememberUpdatedState(draftPlace)
    val currentOnMoveDraftPlace by rememberUpdatedState(onMoveDraftPlace)
    val currentOnOccupantsChanged by rememberUpdatedState(onPlaceOccupantsChanged)
    val currentOnRested by rememberUpdatedState(onRested)
    val currentPaddingTop by rememberUpdatedState(paddingTop)
    val currentPaddingBottom by rememberUpdatedState(paddingBottom)

    var hasLocation by remember {
        mutableStateOf(
            isGranted(context, Manifest.permission.ACCESS_FINE_LOCATION) ||
                isGranted(context, Manifest.permission.ACCESS_COARSE_LOCATION)
        )
    }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    var myLocation by remember { mutableStateOf<Location?>(null) }

    // Google's "Turn on device location?" box. Its answer used to be thrown away, which is how the
    // pill could stay on over a phone that had just refused. RESULT_OK means they turned on what it
    // asked for. A no is not always a no to location: the box also comes up when only Google's Location
    // Accuracy is off, and refusing that leaves the phone reporting as before. So the phone is asked.
    val askTurnOn = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result -> onLocationSettled(result.resultCode == Activity.RESULT_OK || PhoneLocation.canReport(context)) }

    val askLocation = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { granted ->
        hasLocation = granted.values.any { it }
        // Refusing the permission is the same answer as refusing the box: this phone will not
        // report a position, so sharing cannot claim to be on.
        if (hasLocation) checkLocationIsOn(context, { askTurnOn.launch(it) }, onLocationSettled)
        else onLocationSettled(false)
    }

    // The phone's location switch, flipped while they are looking at the map — from the quick
    // settings shade, or by another app. Same answer, same decision code as the other two ways in.
    val settled by rememberUpdatedState(onLocationSettled)
    DisposableEffect(Unit) {
        val receiver = PhoneLocation.watchSwitch(context) { canReport -> settled(canReport) }
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }

    // Permission first, then the phone's location switch, then sharing. Runs when the app opens,
    // and again each time the sharing pill is tapped on, which is what keeps the pill and the
    // phone's own switch from disagreeing.
    LaunchedEffect(locationAsk) {
        if (!hasLocation) {
            askLocation.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            )
        } else {
            checkLocationIsOn(context, { askTurnOn.launch(it) }, onLocationSettled)
        }
    }

    // Who is standing together. Worked out when the family changes or the map comes to rest, never
    // on every frame of a drag: the A13 would pay for it, and a group splitting mid-pinch would flicker.
    var restedAt by remember { mutableIntStateOf(0) }
    var groups by remember { mutableStateOf(emptyList<List<String>>()) }
    var joined by remember { mutableStateOf(emptySet<String>()) }
    var placeOccupants by remember { mutableStateOf<Map<String, List<String>>>(emptyMap()) }
    var insidePlacesBefore by remember { mutableStateOf<Map<String, Set<String>>>(emptyMap()) }

    // The group whose bubble is open: who was in it when it was tapped. It stays open only while a
    // group holding all of them still exists (see the grouping effect), so a zoom that pulls an
    // overlap-only group apart closes it. bubbleTap goes up on each tap that should fly the camera in.
    var bubbleUids by remember { mutableStateOf<List<String>?>(null) }
    var returnBubbleUids by remember { mutableStateOf<List<String>?>(null) }
    var returnPlaceId by remember { mutableStateOf<String?>(null) }
    var returnCamera by remember { mutableStateOf<CameraPosition?>(null) }
    var pendingReturnBubble by remember { mutableStateOf<List<String>?>(null) }
    var fromBubbleUid by remember { mutableStateOf<String?>(null) }
    var bubbleTap by remember { mutableIntStateOf(0) }
    var camTick by remember { mutableIntStateOf(0) } // goes up as the camera moves, so the bubble follows its spot
    var placeTap by remember { mutableIntStateOf(0) } // goes up when a pin's edge marker is tapped, to fly to it even if it is already picked
    val currentOnGroupTapped by rememberUpdatedState { uids: List<String> -> bubbleUids = uids; bubbleTap++ }

    // Reports where each dot sits on screen, in pixels, for the edge markers: one per person, and one
    // per group, which is drawn as a single dot.
    val latestMembers by rememberUpdatedState(members)
    val latestGroups by rememberUpdatedState(groups)
    val latestPlaces by rememberUpdatedState(places)
    val latestPlaceOccupants by rememberUpdatedState(placeOccupants)
    val latestNow by rememberUpdatedState(now)
    val latestMe by rememberUpdatedState(me)
    val latestLocation by rememberUpdatedState(myLocation)
    val latestOnProjected by rememberUpdatedState(onProjected)
    fun project(m: MapLibreMap) {
        fun at(p: LatLng) = m.projection.toScreenLocation(p).let { Offset(it.x, it.y) }
        val myUid = FirebaseAuth.getInstance().currentUser?.uid
        val inPlaces = latestPlaceOccupants.values.flatten().toSet()
        val grouped = latestGroups.flatten().toSet()
        val singles = latestMembers.filter { it.uid !in grouped && it.uid !in inPlaces }.mapNotNull { member ->
            val lat = member.lat ?: return@mapNotNull null
            val lng = member.lng ?: return@mapNotNull null
            MapSpot(member.uid, listOf(member.uid), at(LatLng(lat, lng)))
        }
        val byUid = latestMembers.associateBy { it.uid }
        val crowds = latestGroups.mapNotNull { uids ->
            val others = uids.mapNotNull { byUid[it] }
            if (others.isEmpty()) return@mapNotNull null
            val centre = groupCentre(uids, latestMembers, myUid, whereAmI(latestLocation, latestMe)) ?: return@mapNotNull null
            MapSpot(groupFace(others, latestNow).uid, uids, at(centre))
        }
        val placesById = latestPlaces.associateBy { it.id }
        val placeSpots = latestPlaceOccupants.mapNotNull { (placeId, uids) ->
            val place = placesById[placeId] ?: return@mapNotNull null
            val others = uids.filter { it != myUid }.mapNotNull { byUid[it] }
            if (others.isEmpty()) return@mapNotNull null
            val point = at(LatLng(place.lat, place.lng))
            // One person in a pin keeps their own face on the marker. Two or more, me included, are the
            // pin's crowd: same count as the pin's badge, and the marker wears the pin.
            if (uids.size > 1) MapSpot(groupFace(others, latestNow).uid, uids, point, place)
            else MapSpot(others.single().uid, uids, point)
        }
        latestOnProjected(singles + crowds + placeSpots)
    }
    LaunchedEffect(map, members, groups, places, placeOccupants) { map?.let { project(it) } }

    // Rain on the map. The layer goes under the family dots so nobody is painted over, and is taken
    // out again when switched off so its tiles stop being held. It is fetched on switch-on and on
    // each return to the app, then rechecked once an hour while Mogar stays on screen (M, 2026-11-23:
    // nobody watches a weather picture update, so no short polling). A failed fetch leaves whatever
    // frame is already up and waits for the next foreground or the hourly timer.
    //
    // Two things belong to the FIRST attempt after switching on, and to no later one (M, 2026-11-23):
    // the message when it could not, and the message when the map is looking somewhere no weather
    // picture reaches. A return to the app or a recheck is silent. The loading bar is not one of
    // them: it shows for every load, through Rain.lookingUp and then the tiles (WeatherBar).
    //
    // The whole loop sits inside repeatOnLifecycle, so a backgrounded Mogar stops asking RainViewer
    // and takes one fresh frame on coming back. Before this it polled for as long as the process lived.
    val currentOnNotice by rememberUpdatedState(onNotice)
    LaunchedEffect(style, Rain.on) {
        val s = style ?: return@LaunchedEffect
        if (!Rain.on) {
            removeRain(s)
            Rain.lookingUp = false
            return@LaunchedEffect
        }
        var firstAttempt = true
        var shownSatellite: Pair<String, String?>? = null // the Himawari and Meteosat URLs on the map now
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            try {
                while (true) {
                    val loud = firstAttempt
                    firstAttempt = false
                    Rain.lookingUp = true
                    val tiles = withContext(Dispatchers.IO) { runCatching { Rain.latest(context) }.getOrNull() }
                    Rain.lookingUp = false
                    when {
                        tiles == null -> if (loud) currentOnNotice(context.getString(R.string.weather_failed))
                        // A new satellite frame is a new URL, so the whole picture is rebuilt: the old
                        // frame's tiles go with the old source and no seam is left between frames.
                        // Either satellite moving on counts, Himawari's or Meteosat's.
                        s.getLayer(RAIN_LAYER) == null || (tiles.satellite to tiles.meteosat) != shownSatellite -> {
                            showRain(s, tiles)
                            shownSatellite = tiles.satellite to tiles.meteosat
                        }
                        else -> swapRadar(s, tiles)
                    }
                    if (loud && tiles != null) {
                        val lng = map?.cameraPosition?.target?.longitude
                        if (lng != null && !Rain.satelliteCovers(lng, tiles.meteosat != null)) currentOnNotice(context.getString(R.string.weather_no_coverage))
                    }
                    delay(Rain.RECHECK_MS)
                }
            } finally {
                Rain.lookingUp = false
            }
        }
    }

    // What the map area shows until both the map and the first family list are ready. MapLibre
    // answers when a full frame is drawn or loading fails, and Firestore answers when the family
    // list arrives; once both are in, the map, dots and far-away edge markers appear together.
    var mapRendered by remember { mutableStateOf(false) }
    var mapFailed by remember { mutableStateOf(false) }
    var familyDrawn by remember { mutableStateOf(false) }
    var loadTimedOut by remember { mutableStateOf(false) }
    val loadState = resolveMapLoadState(
        mapRendered = mapRendered,
        mapFailed = mapFailed,
        membersLoaded = familyDrawn,
        timedOut = loadTimedOut,
    )

    val myUidNow = FirebaseAuth.getInstance().currentUser?.uid
    val meGrouped = myUidNow != null && (groups.any { myUidNow in it } || placeOccupants.values.any { myUidNow in it })
    val meSelected = myUidNow?.let { it == selectedUid } ?: (selectedUid == "me")

    val mapView = remember {
        MapView(context).apply {
            onCreate(null)
            // fully is the point: this fires on partial renders too, and hiding on the first of
            // them would put the indicator away while the map was still half grey.
            addOnDidFinishRenderingMapListener { fully ->
                if (fully) {
                    mapRendered = true
                }
            }
            addOnDidFailLoadingMapListener { mapFailed = true }
            getMapAsync { m ->
                m.cameraPosition = CameraPosition.Builder().target(PHILIPPINES).zoom(4.8).build()
                // No further out than a world as tall as the screen; past that, blank shows below
                // Antarctica. MapLibre draws the world 512 dp across at zoom 0.
                val screenDp = context.resources.displayMetrics.run { heightPixels / density }
                m.setMinZoomPreference(log2(screenDp / 512.0))
                // The screen's centre can't cross the date line, so panning sideways ends instead of
                // looping round the world forever (M's option A, 2026-09-26, until a globe exists).
                m.setLatLngBoundsForCameraTarget(LatLngBounds.world())
                m.addOnCameraMoveListener { project(m); camTick++ }
                m.addOnCameraIdleListener { project(m); restedAt++; currentOnRested(m.cameraPosition.target ?: PHILIPPINES) }
                // Tilting pulls the blank beyond the poles into view, and nothing here needs it (M's call, 2026-11-02).
                m.uiSettings.isTiltGesturesEnabled = false
                m.setMaxPitchPreference(0.0)
                m.uiSettings.isCompassEnabled = false
                m.uiSettings.isLogoEnabled = false
                m.uiSettings.isAttributionEnabled = false // credit lives under ⋮ > About the map
                m.setStyle(Style.Builder().fromUri(MAP_STYLE)) { s ->
                    addFamilyLayers(s)
                    map = m
                    style = s
                }
                onCrosshairReaderReady {
                    val viewW = width.toFloat()
                    val viewH = height.toFloat()
                    val cy = (currentPaddingTop + (viewH - currentPaddingBottom())) / 2f
                    m.projection.fromScreenLocation(android.graphics.PointF(viewW / 2f, cy))
                }
                // While editing a place, any tap moves the pin there (1A). Otherwise a tap near a dot
                // opens its card, a tap near a place pin opens its card (+ bubble if occupied), and
                // empty map closes both.
                val reach = TAP_REACH_DP * context.resources.displayMetrics.density
                m.addOnMapClickListener { point ->
                    if (currentDraftPlace != null) {
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        currentOnMoveDraftPlace(point)
                        return@addOnMapClickListener true
                    }
                    val at = m.projection.toScreenLocation(point)
                    val hit = m.queryRenderedFeatures(
                        RectF(at.x - reach, at.y - reach, at.x + reach, at.y + reach),
                        "me-dot", "family-dots",
                    ).firstOrNull()
                    if (hit != null) {
                        currentOnPlaceTapped(null)
                        val crowd = hit.getStringProperty("group")
                        if (crowd != null) {
                            currentOnDotTapped(null) // a card that was open makes way
                            currentOnGroupTapped(crowd.split(","))
                        } else {
                            bubbleUids = null
                            returnBubbleUids = null
                            returnPlaceId = null
                            returnCamera = null
                            pendingReturnBubble = null
                            currentOnDotTapped(hit.getStringProperty("uid"))
                        }
                        return@addOnMapClickListener true
                    }
                    val placeHit = m.queryRenderedFeatures(
                        RectF(at.x - reach, at.y - reach, at.x + reach, at.y + reach),
                        PLACES_PINS_LAYER,
                    ).firstOrNull()
                    bubbleUids = null
                    returnBubbleUids = null
                    returnPlaceId = null
                    returnCamera = null
                    pendingReturnBubble = null
                    currentOnDotTapped(null)
                    currentOnPlaceTapped(placeHit?.getStringProperty("placeId"))
                    placeHit != null
                }
                m.addOnMapLongClickListener { point ->
                    if (currentDraftPlace != null) {
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        currentOnMoveDraftPlace(point)
                        return@addOnMapLongClickListener true
                    }
                    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    currentOnLongPressPlace(point)
                    true
                }
            }
        }
    }

    // The map view needs to hear when the screen starts, pauses and closes.
    DisposableEffect(lifecycle) {
        var started = false
        var resumed = false
        var destroyed = false
        fun pause() { if (resumed) { resumed = false; mapView.onPause() } }
        fun stop() { pause(); if (started) { started = false; mapView.onStop() } }
        fun destroy() { stop(); if (!destroyed) { destroyed = true; mapView.onDestroy() } }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> { started = true; mapView.onStart() }
                Lifecycle.Event.ON_RESUME -> { resumed = true; mapView.onResume() }
                Lifecycle.Event.ON_PAUSE -> pause()
                Lifecycle.Event.ON_STOP -> stop()
                Lifecycle.Event.ON_DESTROY -> destroy()
                else -> {}
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            // After Leave the app lives on without this screen, so the map is shut by hand, or it stays
            // in memory beside the next family's. Closing the app has already done it.
            destroy()
        }
    }

    // Once the map is loaded and location is allowed, put the blue dot on, follow it, and share it.
    // Only while Mogar is on screen: a location every second drained the battery behind other apps, and
    // ShareService is what shares from there. Adding the observer runs it for the state we are in now.
    DisposableEffect(map, style, hasLocation) {
        val m = map
        val s = style
        val listen = if (m != null && s != null && hasLocation) {
            showMyLocation(context, m, s) { myLocation = it }
        } else null
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) listen?.invoke(true)
            if (event == Lifecycle.Event.ON_STOP) listen?.invoke(false)
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            listen?.invoke(false)
        }
    }

    // My picture, from the record this screen already holds. The phone's own copy only stands in until
    // that record has loaded, so a new location never means reading it again.
    val myPhoto = remember(me) { if (me != null) me.photo else Family.savedPhoto(context) }
    val myPhotoKey = remember(myPhoto) { Photos.key(myPhoto) }

    // My own dot follows my sharing switch: blue, or grey while paused. This is the only place it is
    // drawn: a new location arrives here through myLocation, once.
    LaunchedEffect(map, style, hasLocation, sharing, myPhotoKey, meGrouped, meSelected, myLocation) {
        val s = style ?: return@LaunchedEffect
        val component = map?.locationComponent ?: return@LaunchedEffect
        if (!component.isLocationComponentActivated) return@LaunchedEffect
        (component.lastKnownLocation ?: myLocation)?.let { drawMe(context, s, it, sharing, meGrouped, meSelected, myPhoto) }
    }

    // Redraw the family whenever the list changes, and on each 30-second recheck.
    // Where I am: a live fix first, else what my own record last said.
    fun myPlace() = whereAmI(myLocation, me)
    LaunchedEffect(map, members, places, draftPlace?.id, draftPlace != null, selectedUid, restedAt, myLocation, me, GroupRadius.meters) {
        val m = map ?: return@LaunchedEffect
        val myUid = FirebaseAuth.getInstance().currentUser?.uid
        val touch = DOT_TOUCH_DP * context.resources.displayMetrics.density
        // Fold anyone inside a place pin (except the person currently picked, or while editing that pin).
        val activePlaces = if (draftPlace != null) places.filter { it.id != draftPlace.id } else places
        val peopleSpots = members.filter { it.uid != selectedUid && it.lat != null && it.lng != null }
            .map { Triple(it.uid, it.lat!!, it.lng!!) } +
            listOfNotNull(if (myUid != null && myUid != selectedUid) myPlace()?.let { Triple(myUid, it.latitude, it.longitude) } else null)
        val occ = Places.occupants(activePlaces, peopleSpots, insidePlacesBefore)
        placeOccupants = occ
        insidePlacesBefore = occ.mapValues { it.value.toSet() }
        currentOnOccupantsChanged(occ.mapValues { it.value.size })
        val inAnyPlace = occ.values.flatten().toSet()

        fun spot(uid: String, at: LatLng) = m.projection.toScreenLocation(at).let { Grouping.Spot(uid, at.latitude, at.longitude, it.x, it.y) }
        // The person picked, and anyone folded into a place pin, are left out of ordinary groups.
        val spots = members.filter { it.uid != selectedUid && it.uid !in inAnyPlace && it.lat != null && it.lng != null }
            .map { spot(it.uid, LatLng(it.lat!!, it.lng!!)) } +
            listOfNotNull(if (myUid != null && myUid != selectedUid && myUid !in inAnyPlace) myPlace()?.let { spot(myUid, it) } else null)
        val result = Grouping.group(spots, GroupRadius.meters.toDouble(), touch, joined)
        groups = result.groups.filter { it.size > 1 }
        joined = result.joined
        // The bubble goes with its group: pulled apart by a zoom, or emptied by someone leaving.
        bubbleUids?.let { open -> if (groups.none { it.containsAll(open) }) bubbleUids = null }
        // If we are zooming back out after closing a card opened from a group bubble, reopen the
        // bubble as soon as the group reforms at the restored zoom.
        pendingReturnBubble?.let { pending ->
            if (groups.any { it.containsAll(pending) }) {
                bubbleUids = pending
                pendingReturnBubble = null
            }
        }
    }

    // Choosing a person (from the map, the family box, or the bubble itself), or Show everyone,
    // puts the bubble away: the card or the wide view takes over. If the person was picked outside
    // the bubble, forget any prior group or place to return to.
    LaunchedEffect(selectedUid) {
        if (selectedUid != null) {
            bubbleUids = null
            pendingReturnBubble = null
            if (selectedUid != fromBubbleUid) {
                returnBubbleUids = null
                returnPlaceId = null
                returnCamera = null
            }
            fromBubbleUid = null
        }
    }
    LaunchedEffect(cardDismissed) {
        if (cardDismissed == 0) return@LaunchedEffect
        val backPlace = returnPlaceId
        val uids = returnBubbleUids
        val savedCam = returnCamera
        returnPlaceId = null
        returnBubbleUids = null
        returnCamera = null
        val m = map
        if (backPlace != null) {
            currentOnPlaceTapped(backPlace)
            if (m != null && savedCam != null) {
                m.cancelTransitions()
                m.animateCamera(CameraUpdateFactory.newCameraPosition(savedCam), 700)
            }
            return@LaunchedEffect
        }
        if (uids == null) return@LaunchedEffect
        pendingReturnBubble = uids
        if (m != null && savedCam != null) {
            m.cancelTransitions()
            m.animateCamera(
                CameraUpdateFactory.newCameraPosition(savedCam),
                700,
                object : MapLibreMap.CancelableCallback {
                    override fun onFinish() {}
                    override fun onCancel() { pendingReturnBubble = null }
                },
            )
        }
    }
    LaunchedEffect(fitRequest) {
        bubbleUids = null
        returnBubbleUids = null
        returnPlaceId = null
        returnCamera = null
        pendingReturnBubble = null
    }
    BackHandler(enabled = bubbleUids != null) { bubbleUids = null }

    // Redraw the family whenever the list or the groups change, and on each 30-second recheck.
    LaunchedEffect(style, members, membersLoaded, now, selectedUid, groups, placeOccupants) {
        val s = style ?: return@LaunchedEffect
        val inPlaces = placeOccupants.values.flatten().toSet()
        showFamily(context, s, members, colors, now, selectedUid, groups, inPlaces, myPlace())
        if (membersLoaded) {
            map?.let { project(it) }
            familyDrawn = true
        }
    }

    // Draw the 8-hour GPS trail only for the currently selected member (including "You").
    LaunchedEffect(style, members, me, now, selectedUid, sharing, myLocation) {
        val s = style ?: return@LaunchedEffect
        showSelectedTrail(context, s, members, me, colors, now, selectedUid, sharing, myPlace())
    }

    // Draw labelled family places (with occupant count badges, 2A) and dashed reach rings live.
    LaunchedEffect(style, places, selectedPlaceId, placeOccupants, draftPlace) {
        val s = style ?: return@LaunchedEffect
        val shownPlaces = if (draftPlace == null) places else places.filter { it.id != draftPlace.id } + draftPlace
        val activeSelected = draftPlace?.id ?: selectedPlaceId
        val counts = placeOccupants.mapValues { it.value.size }
        showPlaces(context, s, shownPlaces, activeSelected, counts)
    }

    // Picking a person flies the camera to them, aimed at the gap between the top card and the
    // member card. Closing the card leaves the camera there; only Show everyone zooms back out to
    // fit everyone (M's change, 2026-09-26, to HANDOFF.md section 4).
    val density = context.resources.displayMetrics.density
    val side = (12 * density).toInt()
    val tagRoom = (60 * density).toInt() // the name tag sits above the dot
    fun mine() = myPlace()
    LaunchedEffect(map, selectedUid) {
        val m = map ?: return@LaunchedEffect
        val myUid = FirebaseAuth.getInstance().currentUser?.uid
        val mine = mine()
        if (selectedUid != null) {
            val target = if (selectedUid == myUid) mine else members.find { it.uid == selectedUid }?.let { mm -> mm.lat?.let { LatLng(it, mm.lng ?: return@let null) } }
            if (target == null) return@LaunchedEffect
            // The map stops following my phone once a person is picked.
            if (m.locationComponent.isLocationComponentActivated) m.locationComponent.cameraMode = CameraMode.NONE
            m.cancelTransitions()
            // Wait one frame, so the card that opens with this pick has been measured into paddingBottom.
            withFrameNanos { }
            val zoom = maxOf(m.cameraPosition.zoom, STREET_ZOOM)
            m.animateCamera(
                CameraUpdateFactory.newCameraPosition(
                    CameraPosition.Builder()
                        .target(target)
                        .zoom(zoom)
                        .padding(0.0, (paddingTop + tagRoom).toDouble(), 0.0, paddingBottom().toDouble())
                        .build()
                ),
                700,
            )
        }
    }

    LaunchedEffect(map, selectedPlaceId, draftPlace != null, placeTap) {
        val m = map ?: return@LaunchedEffect
        if (draftPlace != null) return@LaunchedEffect
        val place = places.find { it.id == selectedPlaceId } ?: return@LaunchedEffect
        if (m.locationComponent.isLocationComponentActivated) m.locationComponent.cameraMode = CameraMode.NONE
        m.cancelTransitions()
        withFrameNanos { }
        val zoom = maxOf(m.cameraPosition.zoom, STREET_ZOOM)
        val hasBubble = placeOccupants[place.id].orEmpty().isNotEmpty()
        val topPad = paddingTop + if (hasBubble) (156 * density).toInt() else tagRoom
        m.animateCamera(
            CameraUpdateFactory.newCameraPosition(
                CameraPosition.Builder()
                    .target(LatLng(place.lat, place.lng))
                    .zoom(zoom)
                    .padding(0.0, topPad.toDouble(), 0.0, paddingBottom().toDouble())
                    .build()
            ),
            700,
        )
    }

    fun visibleSpanDp(): Float {
        val hPx = (mapView.height - paddingTop - paddingBottom()).coerceAtLeast(1)
        val wPx = mapView.width.coerceAtLeast(1)
        return minOf(wPx, hPx) / density
    }

    var lastMovedTick by remember { mutableIntStateOf(0) }
    var lastRadiusTick by remember { mutableIntStateOf(0) }

    // Opening the bottom-sheet editor frames the pin and its reach ring in the visible map above.
    LaunchedEffect(map, editorOpenTick) {
        val m = map ?: return@LaunchedEffect
        if (editorOpenTick == 0) return@LaunchedEffect
        val dp = currentDraftPlace ?: return@LaunchedEffect
        if (m.locationComponent.isLocationComponentActivated) m.locationComponent.cameraMode = CameraMode.NONE
        delay(80)
        m.cancelTransitions()
        val zoom = Places.idealZoomForRadius(dp.radiusMeters, dp.lat, visibleSpanDp())
        m.animateCamera(
            CameraUpdateFactory.newCameraPosition(
                CameraPosition.Builder()
                    .target(LatLng(dp.lat, dp.lng))
                    .zoom(zoom)
                    .padding(0.0, paddingTop.toDouble(), 0.0, paddingBottom().toDouble())
                    .build()
            ),
            450,
        )
    }

    // Tapping the map while editing moves the pin and centers on the new spot at the current zoom.
    LaunchedEffect(map, draftPlace?.lat, draftPlace?.lng) {
        val m = map ?: return@LaunchedEffect
        val dp = draftPlace ?: return@LaunchedEffect
        if (editorOpenTick == 0) return@LaunchedEffect
        if (lastMovedTick != editorOpenTick) {
            lastMovedTick = editorOpenTick
            return@LaunchedEffect
        }
        m.animateCamera(
            CameraUpdateFactory.newCameraPosition(
                CameraPosition.Builder()
                    .target(LatLng(dp.lat, dp.lng))
                    .zoom(m.cameraPosition.zoom)
                    .padding(0.0, paddingTop.toDouble(), 0.0, paddingBottom().toDouble())
                    .build()
            ),
            300,
        )
    }

    // Resizing the reach ring only adjusts zoom when it nears the viewport edges or gets too small.
    LaunchedEffect(map, draftPlace?.radiusMeters, draftPlace?.notify) {
        val m = map ?: return@LaunchedEffect
        val dp = draftPlace ?: return@LaunchedEffect
        if (editorOpenTick == 0 || !dp.notify) return@LaunchedEffect
        if (lastRadiusTick != editorOpenTick) {
            lastRadiusTick = editorOpenTick
            return@LaunchedEffect
        }
        val nextZoom = Places.adjustedZoomForRadius(m.cameraPosition.zoom, dp.radiusMeters, dp.lat, visibleSpanDp())
            ?: return@LaunchedEffect
        m.easeCamera(
            CameraUpdateFactory.newCameraPosition(
                CameraPosition.Builder()
                    .target(LatLng(dp.lat, dp.lng))
                    .zoom(nextZoom)
                    .padding(0.0, paddingTop.toDouble(), 0.0, paddingBottom().toDouble())
                    .build()
            ),
            220,
        )
    }

    // Tapping a group centres on it at the current zoom so the bubble opens without splitting an
    // overlap-only group apart. Picking a member inside the bubble is what zooms in to street level.
    LaunchedEffect(map, bubbleTap) {
        val m = map ?: return@LaunchedEffect
        val open = bubbleUids ?: return@LaunchedEffect
        val target = groupCentre(open, members, FirebaseAuth.getInstance().currentUser?.uid, myPlace()) ?: return@LaunchedEffect
        if (m.locationComponent.isLocationComponentActivated) m.locationComponent.cameraMode = CameraMode.NONE
        m.cancelTransitions()
        onZoomedIn()
        withFrameNanos { }
        m.animateCamera(
            CameraUpdateFactory.newCameraPosition(
                CameraPosition.Builder()
                    .target(target)
                    .zoom(m.cameraPosition.zoom)
                    .padding(0.0, (paddingTop + tagRoom).toDouble(), 0.0, paddingBottom().toDouble())
                    .build()
            ),
            700,
        )
    }

    // Switching weather on from closer than WEATHER_ZOOM would show nothing (the satellite is hidden
    // above SATELLITE_HIDE_ABOVE), so the camera pulls out to WEATHER_ZOOM, keeping where it is
    // looking. Already at or past that, it stays put.
    LaunchedEffect(map, weatherZoomAsk) {
        val m = map ?: return@LaunchedEffect
        if (weatherZoomAsk == 0) return@LaunchedEffect
        if (m.cameraPosition.zoom > WEATHER_ZOOM) {
            m.animateCamera(CameraUpdateFactory.zoomTo(WEATHER_ZOOM), 700)
        }
    }

    LaunchedEffect(map, fitRequest) {
        val m = map ?: return@LaunchedEffect
        if (fitRequest == 0) return@LaunchedEffect
        val points = members.mapNotNull { mm -> mm.lat?.let { LatLng(it, mm.lng ?: return@let null) } } + listOfNotNull(mine())
        when {
            points.size >= 2 -> m.animateCamera(
                CameraUpdateFactory.newLatLngBounds(
                    LatLngBounds.Builder().includes(points).build(),
                    side + tagRoom, paddingTop + tagRoom, side + tagRoom, paddingBottom() + side,
                ),
                700,
            )
            points.size == 1 -> m.animateCamera(
                CameraUpdateFactory.newCameraPosition(
                    CameraPosition.Builder()
                        .target(points[0])
                        .zoom(STREET_ZOOM)
                        .padding(0.0, paddingTop.toDouble(), 0.0, paddingBottom().toDouble())
                        .build()
                ),
                700,
            )
        }
    }

    // The third outcome, and the only place a clock belongs: the network is alive enough not to
    // fail and too slow to draw, so neither listener above ever fires. Also caps how long we wait
    // on Firestore once the map is already drawn, so a stalled family read never traps the screen.
    LaunchedEffect(Unit) {
        delay(MAP_SLOW_AFTER_MS)
        if (loadState != MapLoadState.DONE) loadTimedOut = true
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())
        if (loadState == MapLoadState.DONE) {
            edgeMarkers { spot ->
                currentOnDotTapped(null) // a card that was open makes way
                if (spot.place != null) {
                    currentOnPlaceTapped(spot.place.id)
                    placeTap++
                } else {
                    currentOnGroupTapped(spot.uids)
                }
            }
            val m = map
            val openPlace = if (draftPlace == null) places.firstOrNull { it.id == selectedPlaceId } else null
            val openPlaceOcc = openPlace?.let { placeOccupants[it.id].orEmpty() }.orEmpty()
            val open = bubbleUids?.let { u -> groups.firstOrNull { g -> g.containsAll(u) } }
            val centre = if (open != null) groupCentre(open, members, FirebaseAuth.getInstance().currentUser?.uid, myPlace()) else null
            if (openPlace != null && openPlaceOcc.isNotEmpty() && m != null) {
                val inPlace = people.filter { it.uid in openPlaceOcc }.sortedWith(compareBy({ !it.isYou }, { it.name.lowercase() }))
                val placeLatLng = LatLng(openPlace.lat, openPlace.lng)
                BubbleLayer(
                    spot = { camTick.let { m.projection.toScreenLocation(placeLatLng) }.let { Offset(it.x, it.y) } },
                    people = inPlace,
                    now = now,
                    aboveSpot = 48.dp,
                    onPick = { uid ->
                        returnPlaceId = openPlace.id
                        returnBubbleUids = null
                        returnCamera = CameraPosition.Builder(m.cameraPosition).target(placeLatLng).build()
                        fromBubbleUid = uid
                        onGroupPick(uid)
                    },
                )
            } else if (open != null && m != null && centre != null) {
                val inBubble = people.filter { it.uid in open }.sortedWith(compareBy({ !it.isYou }, { it.name.lowercase() }))
                BubbleLayer(
                    spot = { camTick.let { m.projection.toScreenLocation(centre) }.let { Offset(it.x, it.y) } },
                    people = inBubble,
                    now = now,
                    onPick = { uid ->
                        returnBubbleUids = open
                        returnPlaceId = null
                        returnCamera = CameraPosition.Builder(m.cameraPosition).target(centre).build()
                        fromBubbleUid = uid
                        onGroupPick(uid)
                    },
                )
            }
        }
        MapLoadingOverlay(loadState)
    }
}

// Its own function so that the bubble following the camera redraws only itself, not the whole map screen.
@Composable
private fun BubbleLayer(spot: () -> Offset, people: List<Person>, now: Long, onPick: (String) -> Unit, aboveSpot: Dp = 30.dp) {
    GroupBubble(people = people, now = now, anchor = spot(), onPick = onPick, aboveSpot = aboveSpot)
}

// Where I am: a live fix first, else what my own record last said.
internal fun whereAmI(location: Location?, me: Member?): LatLng? =
    location?.let { LatLng(it.latitude, it.longitude) } ?: me?.let { mm -> mm.lat?.let { LatLng(it, mm.lng ?: return@let null) } }

// The middle of a group's people, which is where its one dot is drawn. I count, using where I am.
private fun groupCentre(uids: List<String>, members: List<Member>, myUid: String?, myPlace: LatLng?): LatLng? {
    val byUid = members.associateBy { it.uid }
    val spots = uids.mapNotNull { byUid[it] }.mapNotNull { m -> m.lat?.let { LatLng(it, m.lng ?: return@let null) } } +
        listOfNotNull(if (myUid != null && myUid in uids) myPlace else null)
    if (spots.isEmpty()) return null
    return LatLng(spots.map { it.latitude }.average(), spots.map { it.longitude }.average())
}

// Asks Google whether the phone's location is on. If it's off, shows the box that turns it on and
// leaves the answer to that box; otherwise it answers here.
private fun checkLocationIsOn(
    context: Context,
    showTurnOnBox: (IntentSenderRequest) -> Unit,
    whenSettled: (allowed: Boolean) -> Unit,
) {
    val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 10_000L).build()
    val settings = LocationSettingsRequest.Builder().addLocationRequest(request).setAlwaysShow(true).build()
    LocationServices.getSettingsClient(context)
        .checkLocationSettings(settings)
        .addOnSuccessListener { whenSettled(true) }
        .addOnFailureListener { e ->
            if (e is ResolvableApiException) {
                showTurnOnBox(IntentSenderRequest.Builder(e.resolution).build())
            } else {
                // Not something a box can fix (no Play services, for one). Ask the phone itself
                // rather than assuming either way, so sharing is judged on what it can really do.
                whenSettled(PhoneLocation.canReport(context))
            }
        }
}

// Turns on the blue dot and sends my location at most once a minute while the app is open.
// Returns a function that starts listening for locations (true) or stops (false).
@SuppressLint("MissingPermission") // only called after the permission check above
private fun showMyLocation(context: Context, map: MapLibreMap, style: Style, onLocation: (Location) -> Unit): (Boolean) -> Unit {
    val component = map.locationComponent
    component.activateLocationComponent(
        LocationComponentActivationOptions.builder(context, style)
            .locationComponentOptions(hiddenPuck(context))
            .build()
    )
    component.isLocationComponentEnabled = true
    component.renderMode = RenderMode.NORMAL

    var lastSent = 0L
    fun maybeSend(location: Location, isCached: Boolean = false) {
        onLocation(location)
        val sharingNow = Family.isSharing(context)
        // Only record to TrailStore from the map screen if ShareService isn't already running
        // (and never from a stale cached lastKnownLocation), so raw cell/Wi-Fi fixes never
        // interleave with ShareService's Fused GPS stream (M's pick A, 2026-12-23).
        val shouldRecordTrail = !isCached && !ShareService.isRunning
        if (sharingNow && shouldRecordTrail) TrailStore.record(context, location)
        val enteredRing = !isCached && !ShareService.isRunning &&
            PlaceArrivalNotifier.shouldSendImmediateOnRingEntry(location)
        val now = SystemClock.elapsedRealtime()
        if (enteredRing || lastSent == 0L || now - lastSent >= SEND_EVERY_MS) {
            lastSent = now
            Family.sendLocation(context, location, recordTrail = shouldRecordTrail, fromMap = true)
        }
    }

    // Zoom in only once a real location arrives. With location off, the map stays on the whole country.
    // A zoom asked for while the camera is still moving onto me gets ignored, so wait for it to arrive.
    var zoomed = false
    val known = component.lastKnownLocation
    component.setCameraMode(CameraMode.TRACKING, object : OnLocationCameraTransitionListener {
        override fun onLocationCameraTransitionFinished(cameraMode: Int) {
            if (known != null && !zoomed) {
                zoomed = true
                component.zoomWhileTracking(15.0)
            }
        }

        override fun onLocationCameraTransitionCanceled(cameraMode: Int) {}
    })
    known?.let { maybeSend(it, isCached = true) }

    val engine = component.locationEngine ?: return {}
    val onFix = object : LocationEngineCallback<LocationEngineResult> {
        override fun onSuccess(result: LocationEngineResult) {
            val location = result.lastLocation ?: return
            if (!zoomed) {
                zoomed = true
                component.zoomWhileTracking(15.0)
            }
            maybeSend(location)
        }

        override fun onFailure(exception: Exception) {}
    }
    var listening = false
    return { on ->
        if (on != listening) {
            listening = on
            if (on) engine.requestLocationUpdates(component.locationEngineRequest, onFix, Looper.getMainLooper())
            else engine.removeLocationUpdates(onFix)
        }
    }
}

// The library's own dot stays on, because the map follows it, but it's invisible: it only takes its colour
// once, so it can't turn grey when sharing is paused. My dot is drawn by drawMe instead.
private fun hiddenPuck(context: Context): LocationComponentOptions {
    val clear = android.graphics.Color.TRANSPARENT
    return LocationComponentOptions.builder(context)
        .foregroundTintColor(clear)
        .backgroundTintColor(clear)
        .foregroundStaleTintColor(clear)
        .backgroundStaleTintColor(clear)
        .bearingTintColor(clear)
        .accuracyAlpha(0f)
        .elevation(0f)
        .build()
}

// Adds the picture for one marker to the map's cache if it isn't there yet, and returns its id.
private fun markerImage(
    context: Context,
    style: Style,
    state: Markers.State,
    name: String,
    selected: Boolean,
    you: Boolean = false,
    photo: ByteArray? = null,
    color: Int = MogarColors.FamilyGreen.toArgb(),
    count: Int = 0,
): String {
    val id = Markers.id(state, name, selected, you, photo, color, count)
    if (style.getImage(id) == null) style.addImage(id, Markers.draw(context, state, name, selected, you, photo, color, count))
    return id
}

private fun placeMarkerImage(context: Context, style: Style, place: FamilyPlace, selected: Boolean, count: Int = 0): String {
    val id = PlaceMarkers.id(place, selected, count)
    if (style.getImage(id) == null) style.addImage(id, PlaceMarkers.draw(context, place, selected, count))
    return id
}

private fun showPlaces(
    context: Context,
    style: Style,
    places: List<FamilyPlace>,
    selectedPlaceId: String?,
    counts: Map<String, Int> = emptyMap(),
) {
    val zoneFeatures = places.filter { it.notify }.map { place ->
        val ring = Places.circleRing(place.lat, place.lng, place.radiusMeters.toDouble())
            .map { (lng, lat) -> Point.fromLngLat(lng, lat) }
        Feature.fromGeometry(Polygon.fromLngLats(listOf(ring))).apply {
            addStringProperty("color", place.swatch.hex)
            addBooleanProperty("selected", place.id == selectedPlaceId)
        }
    }
    style.getSourceAs<GeoJsonSource>(PLACES_ZONE_SOURCE)?.setGeoJson(FeatureCollection.fromFeatures(zoneFeatures))

    val pinFeatures = places.map { place ->
        Feature.fromGeometry(Point.fromLngLat(place.lng, place.lat)).apply {
            addStringProperty("placeId", place.id)
            addStringProperty("icon", placeMarkerImage(context, style, place, place.id == selectedPlaceId, counts[place.id] ?: 0))
        }
    }
    style.getSourceAs<GeoJsonSource>(PLACES_SOURCE)?.setGeoJson(FeatureCollection.fromFeatures(pinFeatures))
}

// My dot: primary while sharing, grey while paused, with a "You" tag above it.
// hidden: I am standing in a group, so the group's dot draws me and this one must not.
private fun drawMe(context: Context, style: Style, location: Location, sharing: Boolean, hidden: Boolean, selected: Boolean, photo: ByteArray?) {
    if (hidden) {
        style.getSourceAs<GeoJsonSource>(ME_SOURCE)?.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
        return
    }
    val state = if (sharing) Markers.State.YOU else Markers.State.PAUSED
    val me = Feature.fromGeometry(Point.fromLngLat(location.longitude, location.latitude)).apply {
        addStringProperty("uid", FirebaseAuth.getInstance().currentUser?.uid ?: "me")
        addStringProperty(
            "icon",
            markerImage(context, style, state, context.getString(R.string.you), selected = selected, you = true, photo = photo),
        )
    }
    style.getSourceAs<GeoJsonSource>(ME_SOURCE)?.setGeoJson(me)
}

// Puts the whole weather picture on the map: satellite, coastline, radar. Called when it is switched
// on, and again whenever the satellite frame has moved on (its URL carries the frame time). A recheck
// that finds the same satellite frame goes through swapRadar and leaves the satellite alone.
private fun showRain(style: Style, tiles: Rain.Tiles) {
    removeRain(style)

    // The satellite tile is opaque, so where it goes in the stack decides what survives it. Slid in
    // under BOUNDARY_ANCHOR it covers the land, water and road work while borders and every label
    // ride on top, which is how a weather picture is meant to read. The fallbacks only matter if
    // Liberty is restyled under us: the layer still lands somewhere sane rather than not at all.
    val anchor = when {
        style.getLayer(BOUNDARY_ANCHOR) != null -> BOUNDARY_ANCHOR
        else -> style.layers.firstOrNull { it is SymbolLayer }?.id ?: "family-dots"
    }
    style.addSource(
        RasterSource(
            SATELLITE_SOURCE,
            TileSet("2.2.0", tiles.satellite).apply { maxZoom = Rain.SATELLITE_MAX_ZOOM },
            256,
        )
    )
    val satellite = RasterLayer(SATELLITE_LAYER, SATELLITE_SOURCE)
    style.addLayerBelow(satellite, anchor)
    // Set after the add, which is the order MapLibre documents for a layer's zoom range.
    satellite.maxZoom = SATELLITE_HIDE_ABOVE

    // Meteosat, for the half of the world Himawari cannot see (see Eumetsat), directly above
    // Himawari and fenced at 65E so the two meet there rather than overlap. Same zoom ceiling and
    // same hide-above as Himawari. Missing when its frame list could not be read: the rest goes up.
    if (tiles.meteosat != null) {
        style.addSource(
            RasterSource(
                METEOSAT_SOURCE,
                TileSet("2.2.0", tiles.meteosat).apply {
                    maxZoom = Rain.SATELLITE_MAX_ZOOM
                    setBounds(Eumetsat.FENCE_WEST, Eumetsat.FENCE_SOUTH, Eumetsat.FENCE_EAST, Eumetsat.FENCE_NORTH)
                },
                256,
            )
        )
        val meteosat = RasterLayer(METEOSAT_LAYER, METEOSAT_SOURCE)
        style.addLayerAbove(meteosat, SATELLITE_LAYER)
        meteosat.maxZoom = SATELLITE_HIDE_ABOVE
    }

    // The coastline, traced straight off the ocean polygons already in the vector source the base
    // map is drawn from -- no second download, no second source. Dark rather than white because the
    // backdrop is always satellite imagery here, where the sea reads mid-grey and a cloud top reads
    // white: a dark line is the one colour legible against both. Filtered to class == "ocean"
    // (verified in OpenFreeMap's z=9 Manila tile, M, 2027-01-01, 3A) so inland lakes and wide rivers
    // are not outlined over the clouds. It dies with the satellite.
    val vector = style.sources.firstOrNull { it is VectorSource }?.id
    if (vector != null) {
        val coast = LineLayer(COAST_LAYER, vector)
            .withSourceLayer(WATER_SOURCE_LAYER)
            .withFilter(eq(get("class"), literal("ocean")))
        coast.setProperties(lineColor("#1A1A1A"), lineWidth(1.2f), lineOpacity(0.85f))
        style.addLayerAbove(coast, topSatellite(style))
        coast.maxZoom = SATELLITE_HIDE_ABOVE
    }

    addRadar(style, tiles)
}

// A new radar frame is a new tile URL, not new data at the same one, so the source is rebuilt
// rather than updated. Only the rain, radar and EUMETSAT's: the satellites and the coastline stay.
private fun swapRadar(style: Style, tiles: Rain.Tiles) {
    removeRadar(style)
    addRadar(style, tiles)
}

private fun removeRadar(style: Style) {
    style.getLayer(EUMETSAT_RAIN_LAYER)?.let { style.removeLayer(it) }
    style.getSource(EUMETSAT_RAIN_SOURCE)?.let { style.removeSource(it) }
    style.getLayer(RAIN_LAYER)?.let { style.removeLayer(it) }
    style.getSource(RAIN_SOURCE)?.let { style.removeSource(it) }
}

private fun addRadar(style: Style, tiles: Rain.Tiles) {
    // Capped, or above zoom 7 RainViewer serves its "Zoom Level Not Supported" picture instead of
    // weather -- see Rain.RADAR_MAX_ZOOM. Capped, the zoom-7 tile is stretched instead, so rain
    // still shows on a street-level map, in kilometre-wide blocks.
    style.addSource(
        RasterSource(
            RAIN_SOURCE,
            TileSet("2.2.0", tiles.radar).apply { maxZoom = Rain.RADAR_MAX_ZOOM },
            256,
        )
    )
    // Above both satellites: Meteosat is opaque, and under it the radar over Europe would vanish.
    style.addLayerAbove(
        RasterLayer(RAIN_LAYER, RAIN_SOURCE).withProperties(rasterOpacity(0.65f)),
        topSatellite(style),
    )

    // EUMETSAT's rain, where radar does not reach (Libya). Already in the radar's colours and
    // already blank wherever the radar has coverage (WeatherColours), so the two never overlap;
    // same opacity, so rain looks the same either side (M, 2026-12-15: "Same 0.65"). Shown at every
    // zoom like the radar, since over Libya it is the only rain there is.
    if (tiles.eumetsatRain != null) {
        style.addSource(
            RasterSource(
                EUMETSAT_RAIN_SOURCE,
                TileSet("2.2.0", tiles.eumetsatRain).apply {
                    maxZoom = Eumetsat.RAIN_MAX_ZOOM
                    setBounds(Eumetsat.FENCE_WEST, Eumetsat.FENCE_SOUTH, Eumetsat.FENCE_EAST, Eumetsat.FENCE_NORTH)
                },
                256,
            )
        )
        style.addLayerAbove(
            RasterLayer(EUMETSAT_RAIN_LAYER, EUMETSAT_RAIN_SOURCE).withProperties(rasterOpacity(0.65f)),
            RAIN_LAYER,
        )
    }
}

// The higher of the two satellite layers: Meteosat when it is up, Himawari when it is not.
private fun topSatellite(style: Style): String =
    if (style.getLayer(METEOSAT_LAYER) != null) METEOSAT_LAYER else SATELLITE_LAYER

private fun removeRain(style: Style) {
    removeRadar(style)
    // The coastline borrows the base map's own source, so the layer goes and the source stays.
    style.getLayer(COAST_LAYER)?.let { style.removeLayer(it) }
    style.getLayer(METEOSAT_LAYER)?.let { style.removeLayer(it) }
    style.getSource(METEOSAT_SOURCE)?.let { style.removeSource(it) }
    style.getLayer(SATELLITE_LAYER)?.let { style.removeLayer(it) }
    style.getSource(SATELLITE_SOURCE)?.let { style.removeSource(it) }
}

// Family members are drawn from one list of points, each with its own picture (see Markers).
// Pictures keep their size at every zoom and never hide each other. The selected member's trail
// sits right underneath the dots so pins and name tags stay legible.
private fun addFamilyLayers(style: Style) {
    // Labelled places and their dashed reach-zone rings sit below trails and person dots so family
    // members remain clearly visible when standing inside a place.
    style.addSource(GeoJsonSource(PLACES_ZONE_SOURCE, FeatureCollection.fromFeatures(emptyList())))
    style.addLayer(
        FillLayer(PLACES_ZONE_FILL_LAYER, PLACES_ZONE_SOURCE).withProperties(
            fillColor(toColor(get("color"))),
            fillOpacity(switchCase(get("selected"), literal(0.20f), literal(0.11f))),
        )
    )
    style.addLayer(
        LineLayer(PLACES_ZONE_LINE_LAYER, PLACES_ZONE_SOURCE).withProperties(
            lineColor(toColor(get("color"))),
            lineWidth(switchCase(get("selected"), literal(2.4f), literal(1.7f))),
            lineOpacity(switchCase(get("selected"), literal(0.95f), literal(0.75f))),
            lineDasharray(arrayOf(4.0f, 3.0f)),
        )
    )
    style.addSource(GeoJsonSource(PLACES_SOURCE, FeatureCollection.fromFeatures(emptyList())))
    style.addLayer(
        SymbolLayer(PLACES_PINS_LAYER, PLACES_SOURCE).withProperties(
            iconImage(get("icon")),
            iconAnchor(ICON_ANCHOR_CENTER),
            iconAllowOverlap(true),
            iconIgnorePlacement(true),
        )
    )

    // The newest solid run sits on a lineMetrics source so lineGradient can fade old -> recent.
    // Everything else, solid or broken, sits on a standard source, each run carrying its own
    // strength; the "broken" property says which of the two layers draws it.
    style.addSource(GeoJsonSource(TRAIL_OLDER_SOURCE, FeatureCollection.fromFeatures(emptyList())))
    style.addSource(
        GeoJsonSource(
            TRAIL_SOURCE,
            FeatureCollection.fromFeatures(emptyList()),
            GeoJsonOptions().withLineMetrics(true),
        )
    )
    style.addSource(GeoJsonSource(TRAIL_START_SOURCE, FeatureCollection.fromFeatures(emptyList())))
    style.addLayer(
        LineLayer(TRAIL_OLDER_CASING_LAYER, TRAIL_OLDER_SOURCE).withProperties(
            lineColor(android.graphics.Color.WHITE),
            lineWidth(switchCase(get("broken"), literal(5.5f), literal(6.5f))),
            lineOpacity(get("casing")),
            lineCap(LINE_CAP_ROUND),
            lineJoin(LINE_JOIN_ROUND),
        )
    )
    style.addLayer(
        LineLayer(TRAIL_OLDER_SOLID_LAYER, TRAIL_OLDER_SOURCE).withProperties(
            lineColor(Markers.YOU_COLOR),
            lineWidth(4.0f),
            lineOpacity(get("alpha")),
            lineCap(LINE_CAP_ROUND),
            lineJoin(LINE_JOIN_ROUND),
        ).withFilter(eq(get("broken"), false))
    )
    style.addLayer(
        LineLayer(TRAIL_CASING_LAYER, TRAIL_SOURCE).withProperties(
            lineColor(android.graphics.Color.WHITE),
            lineWidth(6.5f),
            lineOpacity(0.90f),
            lineCap(LINE_CAP_ROUND),
            lineJoin(LINE_JOIN_ROUND),
        )
    )
    style.addLayer(
        LineLayer(TRAIL_SOLID_LAYER, TRAIL_SOURCE).withProperties(
            lineColor(Markers.YOU_COLOR),
            lineWidth(4.0f),
            lineOpacity(1.0f),
            lineCap(LINE_CAP_ROUND),
            lineJoin(LINE_JOIN_ROUND),
        )
    )
    style.addLayer(
        LineLayer(TRAIL_DASHED_LAYER, TRAIL_OLDER_SOURCE).withProperties(
            lineColor(Markers.YOU_COLOR),
            lineWidth(3.5f),
            lineOpacity(get("alpha")),
            lineCap(LINE_CAP_BUTT),
            lineJoin(LINE_JOIN_ROUND),
            lineDasharray(arrayOf(2.2f, 1.8f)),
        ).withFilter(eq(get("broken"), true))
    )
    style.addLayer(
        CircleLayer(TRAIL_START_LAYER, TRAIL_START_SOURCE).withProperties(
            circleRadius(5.0f),
            circleColor(android.graphics.Color.WHITE),
            circleStrokeWidth(2.5f),
            circleStrokeColor(Markers.YOU_COLOR),
        )
    )

    style.addSource(GeoJsonSource(FAMILY_SOURCE, FeatureCollection.fromFeatures(emptyList())))
    style.addLayer(
        SymbolLayer("family-dots", FAMILY_SOURCE).withProperties(
            iconImage(get("icon")),
            iconAnchor(ICON_ANCHOR_CENTER),
            iconAllowOverlap(true),
            iconIgnorePlacement(true),
        )
    )

    // My own dot, drawn last so it sits on top.
    style.addSource(GeoJsonSource(ME_SOURCE, FeatureCollection.fromFeatures(emptyList())))
    style.addLayer(
        SymbolLayer("me-dot", ME_SOURCE).withProperties(
            iconImage(get("icon")),
            iconAnchor(ICON_ANCHOR_CENTER),
            iconAllowOverlap(true),
            iconIgnorePlacement(true),
        )
    )
}

// Draws the 8-hour GPS trail for whoever is currently selected (M's rulings, 2026-12-19, 12-23 & 12-24):
// gently smoothed at draw time, fading from faint tail to solid bright live dot by minutes while
// active, broken over any stretch Mogar did not record, and evenly faded dashed while paused.
// Clears immediately when no card is open.
private fun showSelectedTrail(
    context: Context,
    style: Style,
    members: List<Member>,
    me: Member?,
    colors: Map<String, Int>,
    now: Long,
    selectedUid: String?,
    sharing: Boolean,
    myPlace: LatLng?,
) {
    val lineSource = style.getSourceAs<GeoJsonSource>(TRAIL_SOURCE) ?: return
    val olderSource = style.getSourceAs<GeoJsonSource>(TRAIL_OLDER_SOURCE) ?: return
    val startSource = style.getSourceAs<GeoJsonSource>(TRAIL_START_SOURCE) ?: return
    val empty = FeatureCollection.fromFeatures(emptyList())
    fun clear() {
        lineSource.setGeoJson(empty)
        olderSource.setGeoJson(empty)
        startSource.setGeoJson(empty)
    }
    if (selectedUid == null) {
        clear()
        return
    }

    val myUid = FirebaseAuth.getInstance().currentUser?.uid
    val isMe = (myUid != null && selectedUid == myUid) || selectedUid == "me"
    val points: List<TrailPoint>
    val liveLat: Double?
    val liveLng: Double?
    val liveTime: Long?
    val color: Int
    val paused: Boolean

    if (isMe) {
        points = TrailStore.current(context, now).ifEmpty { me?.trail.orEmpty() }
        liveLat = myPlace?.latitude
        liveLng = myPlace?.longitude
        liveTime = if (sharing) now else me?.updatedAtMillis
        color = Markers.YOU_COLOR
        paused = !sharing
    } else {
        val member = members.find { it.uid == selectedUid }
        if (member == null) {
            clear()
            return
        }
        points = member.trail
        liveLat = member.lat
        liveLng = member.lng
        liveTime = member.updatedAtMillis
        color = colors[member.uid] ?: MogarColors.FamilyGreen.toArgb()
        paused = !member.sharing
    }

    val runs = Trail.runs(points, now, liveLat, liveLng, liveTime)
    if (runs.isEmpty()) {
        clear()
        return
    }

    val start = runs.first().points.first()
    startSource.setGeoJson(Feature.fromGeometry(Point.fromLngLat(start.lng, start.lat)))

    fun line(run: TrailRun): LineString {
        val drawn = if (run.recorded) Trail.smooth(run.points) else run.points
        return LineString.fromLngLats(drawn.map { Point.fromLngLat(it.lng, it.lat) })
    }

    // Paused: the whole trail is broken, so a stretch with sharing off looks like the rest of it.
    val fadeFrom = Trail.tripStart(runs)
    val newest = if (paused) null else runs.lastOrNull { it.recorded }
    lineSource.setGeoJson(newest?.let { FeatureCollection.fromFeatures(listOf(Feature.fromGeometry(line(it)))) } ?: empty)
    olderSource.setGeoJson(
        FeatureCollection.fromFeatures(
            runs.filter { it !== newest }.map { run ->
                val broken = paused || !run.recorded
                val alpha = if (broken) BROKEN_ALPHA else Trail.runAlpha(run, now, fadeFrom)
                Feature.fromGeometry(line(run)).apply {
                    addBooleanProperty("broken", broken)
                    addNumberProperty("alpha", alpha)
                    addNumberProperty("casing", if (broken) 0.50 else casingAlpha(alpha))
                }
            }
        )
    )
    style.getLayerAs<LineLayer>(TRAIL_OLDER_SOLID_LAYER)?.setProperties(lineColor(color))
    style.getLayerAs<LineLayer>(TRAIL_DASHED_LAYER)?.setProperties(lineColor(color))

    val stops = newest?.let { Trail.fadeStops(Trail.smooth(it.points), now, fadeFrom) }
    if (stops != null) {
        val r = android.graphics.Color.red(color)
        val g = android.graphics.Color.green(color)
        val b = android.graphics.Color.blue(color)
        val colorStops = stops.map { (p, a) -> stop(p, rgba(r, g, b, a)) }.toTypedArray()
        val casingStops = stops.map { (p, a) -> stop(p, rgba(255, 255, 255, casingAlpha(a))) }.toTypedArray()
        style.getLayerAs<LineLayer>(TRAIL_CASING_LAYER)?.setProperties(
            lineOpacity(1.0f),
            lineGradient(interpolate(linear(), lineProgress(), *casingStops)),
        )
        style.getLayerAs<LineLayer>(TRAIL_SOLID_LAYER)?.setProperties(
            lineGradient(interpolate(linear(), lineProgress(), *colorStops)),
        )
    }

    val startAlpha = when {
        paused -> 0.55f
        stops != null && runs.first() === newest -> stops.first().second.toFloat().coerceAtLeast(0.45f)
        else -> 0.45f
    }
    style.getLayerAs<CircleLayer>(TRAIL_START_LAYER)?.setProperties(
        circleStrokeColor(color),
        circleOpacity(startAlpha),
        circleStrokeOpacity(startAlpha),
    )
}

// How strong a broken stretch is drawn, and a paused person's whole trail with it.
private const val BROKEN_ALPHA = 0.55

// The white edge under a solid trail, a little weaker than the line on top of it.
private fun casingAlpha(alpha: Double): Double = (alpha * 0.90).coerceIn(0.18, 0.90)

private fun showFamily(
    context: Context, style: Style, members: List<Member>, colors: Map<String, Int>, now: Long, selectedUid: String?,
    groups: List<List<String>>, inPlaces: Set<String>, myPlace: LatLng?,
) {
    val myUid = FirebaseAuth.getInstance().currentUser?.uid
    val grouped = groups.flatten().toSet()
    // Someone with no position yet has a row but no dot. Someone inside a place pin folds into that pin.
    val single = members.filter { it.uid !in grouped && it.uid !in inPlaces }.mapNotNull { member ->
        val lat = member.lat ?: return@mapNotNull null
        val lng = member.lng ?: return@mapNotNull null
        Feature.fromGeometry(Point.fromLngLat(lng, lat)).apply {
            addStringProperty("uid", member.uid)
            addStringProperty("name", member.name)
            addStringProperty("state", member.dotState(now))
            addStringProperty(
                "icon",
                markerImage(
                    context, style, Markers.state(member, now), member.name, member.uid == selectedUid,
                    photo = member.photo, color = colors.getValue(member.uid),
                ),
            )
        }
    }

    // A group is one dot at the middle of its people: the face's picture with the head count on it.
    // Its uid is the face's, so a tap lands on someone real. I am counted but never the face.
    val byUid = members.associateBy { it.uid }
    val crowds = groups.mapNotNull { uids ->
        val people = uids.mapNotNull { byUid[it] }
        val face = groupFace(people, now)
        val centre = groupCentre(uids, members, myUid, myPlace) ?: return@mapNotNull null
        Feature.fromGeometry(Point.fromLngLat(centre.longitude, centre.latitude)).apply {
            addStringProperty("uid", face.uid)
            addStringProperty("name", face.name)
            addStringProperty("group", uids.joinToString(","))
            addStringProperty(
                "icon",
                markerImage(
                    context, style, Markers.state(face, now), face.name, selected = false,
                    photo = face.photo, color = colors.getValue(face.uid), count = uids.size,
                ),
            )
        }
    }
    style.getSourceAs<GeoJsonSource>(FAMILY_SOURCE)?.setGeoJson(FeatureCollection.fromFeatures(single + crowds))
}
