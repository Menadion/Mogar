package io.github.menadion.magus

import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.lifecycleScope
import android.util.Log
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.delay
import org.maplibre.android.MapLibre
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.style.expressions.Expression.stop

// First open asks for a name and a family, then the map shows everyone in it.
class MainActivity : ComponentActivity() {
    // The notification tapped while Mogar was already open. Without setIntent the old intent
    // stays, and without the flag the screen has no way to hear about it.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(AutoUpdate.INSTALL_UPDATE, false)) {
            AutoUpdate.installRequested = true
        }
        ReminderTap.take(this, intent)
        FocusMember.take(this, intent)
    }

    // Back from Android's settings: the Keep running steps may have changed, and with them the gear's dot.
    override fun onResume() {
        super.onResume()
        // Debug builds only, for testing another brand's card on whatever phone is to hand:
        //   am start -n io.github.menadion.magus/.MainActivity --es brand vivo
        KeepRunning.overrideBrand(this, intent?.getStringExtra("brand"))
        //   am start -n io.github.menadion.magus/.MainActivity --es reminderRules "1:10:0:1,2,3,4,5,6,7:ON"
        SharingReminders.debugSeed(this, intent?.getStringExtra("reminderRules"))
        KeepRunning.refresh(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Before super: the window's background is drawn from the manifest theme before Compose
        // has a frame, and that theme follows the phone, not the in-app setting. A forced Light or
        // Dark swaps it here, so a Dark phone no longer flashes white on a cold start.
        ThemeSetting.load(this)
        when (ThemeSetting.mode) {
            ThemeSetting.DARK -> setTheme(R.style.Theme_Mogar_Dark)
            ThemeSetting.LIGHT -> setTheme(R.style.Theme_Mogar_Light)
        }
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        MapLibre.getInstance(this)
        WeatherColours.install()
        Diagnostics.noteAppOpened(this)
        GroupRadius.load(this)
        Rain.load(this)
        Updates.load(this)
        // The check that runs whether or not anyone opens Mogar again. KEEP inside, so this does
        // not restart the day's clock every time the app is opened.
        AutoUpdate.schedule(this)
        // The daily check-in that keeps this phone's record from being cleared as quiet (see
        // Expiry), and one now, which is also what writes the first seenAt after an update.
        Expiry.schedule(this)
        lifecycleScope.launch {
            runCatching { Family.refresh(this@MainActivity) }
                .onFailure { Log.w("Mogar", "check-in on open failed", it) }
        }
        // Does any sharing reminder that came due while Mogar was closed, and sets the next alarm.
        SharingReminders.run(this)
        if (intent?.getBooleanExtra(AutoUpdate.INSTALL_UPDATE, false) == true) {
            AutoUpdate.installRequested = true
        }
        // A reminder tap that started Mogar cold. Not on a recreate: that intent was already acted on.
        if (savedInstanceState == null) {
            ReminderTap.take(this, intent)
            FocusMember.take(this, intent)
        }
        setContent {
            MogarTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    var code by remember { mutableStateOf(Family.savedCode(this)) }
                    val removedFrom = Family.removedFrom(this)
                    val familyCode = if (removedFrom == null) code else null
                    // Put out of the family: said once, over the start screen (M's call, 2026-12-24).
                    if (removedFrom != null) {
                        val seen = { code = null; Family.removalSeen(this) }
                        AlertDialog(
                            onDismissRequest = seen,
                            title = { Text(stringResource(R.string.removed_title)) },
                            text = { Text(stringResource(R.string.removed_text, removedFrom)) },
                            confirmButton = { TextButton(onClick = seen) { Text(stringResource(R.string.ok)) } },
                        )
                    }
                    if (familyCode == null) {
                        SetupScreen(onDone = { code = Family.savedCode(this) })
                    } else {
                        FamilyScreen(familyCode, onLeft = { code = null })
                    }
                }
            }
        }
    }
}

// The map, the top strip with the sharing switch, and the steps that let sharing run in the background.
@Composable
fun FamilyScreen(code: String, onLeft: () -> Unit) {
    val context = LocalContext.current
    // Read straight from Family, not remembered here, so the pill follows a change made anywhere:
    // a declined location box, or the phone's own location switch flipping while Mogar is open.
    val sharing = Family.isSharing(context)
    // True between tapping the pill on and the phone answering: it decides whether that answer
    // commits sharing on, or only records that they wanted it (see onLocationSettled).
    var pillWantsOn by remember { mutableStateOf(false) }
    var pendingLabel by remember { mutableStateOf<String?>(null) }
    var explainBackground by remember { mutableStateOf(false) }
    // Bumped to ask the map's permission-then-location-switch flow to run again (see FamilyMap).
    var locationAsk by remember { mutableIntStateOf(0) }

    var members by remember { mutableStateOf(emptyList<Member>()) }
    var membersLoaded by remember(code) { mutableStateOf(false) }
    var places by remember(code) { mutableStateOf(emptyList<FamilyPlace>()) }
    var selectedPlaceId by rememberSaveable(code) { mutableStateOf<String?>(null) }
    var showPlaceEditor by rememberSaveable(code) { mutableStateOf(false) }
    var editingPlaceId by rememberSaveable(code) { mutableStateOf<String?>(null) }
    var draftName by rememberSaveable(code) { mutableStateOf("") }
    var draftIconKey by rememberSaveable(code) { mutableStateOf(PlaceIcon.HOME.key) }
    var draftColorHex by rememberSaveable(code) { mutableStateOf(PlaceSwatch.SLATE.hex) }
    var draftNotify by rememberSaveable(code) { mutableStateOf(true) }
    var draftRadius by rememberSaveable(code) { mutableIntStateOf(Places.RADIUS_DEFAULT) }
    var draftLat by rememberSaveable(code) { mutableStateOf(0.0) }
    var draftLng by rememberSaveable(code) { mutableStateOf(0.0) }
    var editorOpenTick by remember { mutableIntStateOf(0) }
    var savingPlace by remember { mutableStateOf(false) }
    var placeSaveError by remember { mutableStateOf<String?>(null) }
    var confirmDiscardPlace by rememberSaveable { mutableStateOf(false) }
    var placeOccupantCounts by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    val uiScope = rememberCoroutineScope()
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    var selectedUid by remember { mutableStateOf<String?>(null) }
    // Show everyone stays up from the first pick until it's tapped; closing a card leaves the map
    // where it is (M's call, 2026-09-26). Each tap bumps fitRequest, which the map answers.
    var zoomedIn by remember { mutableStateOf(false) }
    var fitRequest by remember { mutableIntStateOf(0) }
    // Bumped when a member card is closed via its X button or Back (not empty map / Show everyone),
    // so a card opened from a group bubble returns to that group bubble.
    var cardDismissed by remember { mutableIntStateOf(0) }
    // Bumped each time the weather switch goes ON, so the map can pull in from a zoom where the
    // satellite is hidden (see WEATHER_ZOOM). Only a tap bumps it: opening the app with weather
    // already on leaves the camera alone.
    var weatherZoomAsk by remember { mutableIntStateOf(0) }
    // Saveable so a rotation, or the system reclaiming Mogar while they are in the phone's own
    // settings pages, brings them back to the same screen rather than the map.
    var showKeepRunning by rememberSaveable { mutableStateOf(false) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showGroupRadius by rememberSaveable { mutableStateOf(false) }
    var showReminders by rememberSaveable { mutableStateOf(false) }
    // Re-read each time the reminders page closes, so Settings shows the new count.
    val reminderCount = remember(showReminders) { SharingReminders.rules(context).size }
    // Where the main map is looking, for the radius window when this phone has no position to show.
    var lookingAt by remember { mutableStateOf(PHILIPPINES) }
    var crosshairTarget by remember { mutableStateOf<() -> LatLng>({ lookingAt }) }
    var showFamilyPage by rememberSaveable { mutableStateOf(false) }
    var showWhatsNew by remember { mutableStateOf(WhatsNew.dueNow(context)) }
    var showTutorial by rememberSaveable { mutableStateOf(Tutorial.dueNow(context)) }
    // Asked before anything else is shown, and before any diagnostics are sent (see Consent).
    var showConsent by remember { mutableStateOf(Consent.dueNow(context)) }
    var familyName by remember { mutableStateOf(Family.savedFamilyName(context)) }
    var familyCreator by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var joinNotice by remember { mutableStateOf<String?>(null) }
    var me by remember { mutableStateOf<Member?>(null) }
    var showList by remember { mutableStateOf(false) }
    // Heights of the floating cards, so the camera can aim at the gap between them.
    var topHeight by remember { mutableIntStateOf(0) }
    var bottomHeight by remember { mutableIntStateOf(0) }
    val myUid = FirebaseAuth.getInstance().currentUser?.uid

    // Starts background sharing. The first time, also shows how to keep the phone from closing Mogar.
    fun startSharing() {
        ShareService.start(context)
        if (!KeepRunning.introShown(context)) {
            KeepRunning.markIntroShown(context)
            showKeepRunning = true
        }
    }

    // Asks this phone what its brand's settings pages are really called, once per Mogar version,
    // and only with consent. Keyed on showConsent so it runs the moment the box is answered yes,
    // rather than waiting for the next launch (see Probe).
    LaunchedEffect(showConsent) {
        if (!showConsent) Probe.run(context)
    }

    // Everyone else in the family, live. The map and the card both read this one list.
    DisposableEffect(code) {
        FamilySharingNotifier.setScreenOpen(true)
        val registration = Family.listen(context) { list ->
            members = list.filter { it.uid != myUid }
            me = list.find { it.uid == myUid }
            me?.let { Family.cachePhoto(context, it.photo) }
            membersLoaded = true
            FamilySharingNotifier.onMembers(context, list)
        }
        val nameWatch = Family.listenFamily(context) { name, createdBy ->
            if (name != null) familyName = name
            familyCreator = createdBy
        }
        val placesWatch = Places.listen(context) { list -> places = list }
        val codeWatch = Family.listenJoinCode(context)
        onDispose {
            FamilySharingNotifier.setScreenOpen(false)
            registration?.remove()
            nameWatch?.remove()
            placesWatch?.remove()
            codeWatch?.remove()
        }
    }

    LaunchedEffect(places, members, me, membersLoaded) {
        if (!membersLoaded) return@LaunchedEffect
        Places.syncOrphans(code, places, members + listOfNotNull(me), myUid)
        if (selectedPlaceId != null && places.none { it.id == selectedPlaceId }) {
            selectedPlaceId = null
        }
    }

    LaunchedEffect(FocusMember.uid, membersLoaded) {
        val target = FocusMember.uid ?: return@LaunchedEffect
        if (!membersLoaded) return@LaunchedEffect
        FocusMember.uid = null
        showList = false
        showFamilyPage = false
        showSettings = false
        showReminders = false
        selectedUid = target
    }

    // The toggle notice fades after a moment. 3 seconds, not the 1.5 it was: the notice now also
    // carries why sharing switched itself off, which is a sentence rather than a confirmation, and
    // it is the only place that says so.
    LaunchedEffect(notice) {
        if (notice != null) {
            delay(if (notice == joinNotice) 8_000 else 3000)
            notice = null
        }
    }

    // Someone joined and notifications are off, so it is said here, and for longer: it is the only
    // place that says it.
    LaunchedEffect(JoinNotices.onMap) {
        joinNotice = JoinNotices.onMap ?: return@LaunchedEffect
        notice = joinNotice
        JoinNotices.onMap = null
    }

    LaunchedEffect(PlaceArrivalNotifier.onMap) {
        val arrival = PlaceArrivalNotifier.onMap ?: return@LaunchedEffect
        joinNotice = arrival
        notice = arrival
        PlaceArrivalNotifier.onMap = null
    }

    // The weather's loading bar: up while the frames are looked up or any weather tile is coming
    // down (WeatherTraffic), and gone WEATHER_BAR_LINGER_MS after the last one.
    val weatherTiles by WeatherTraffic.inFlight.collectAsState()
    val weatherBusy = Rain.on && (Rain.lookingUp || weatherTiles > 0)
    var weatherBar by remember { mutableStateOf(false) }
    LaunchedEffect(weatherBusy) {
        if (weatherBusy) weatherBar = true
        else {
            delay(WEATHER_BAR_LINGER_MS)
            weatherBar = false
        }
    }
    // Every weather tile of a load failed: "Couldn't load the weather", once until one gets through.
    val weatherFailures by WeatherTraffic.allFailed.collectAsState()
    var weatherFailuresSeen by remember { mutableIntStateOf(WeatherTraffic.allFailed.value) }
    LaunchedEffect(weatherFailures) {
        if (weatherFailures != weatherFailuresSeen) {
            weatherFailuresSeen = weatherFailures
            if (Rain.on) notice = context.getString(R.string.weather_failed)
        }
    }

    // Once a day, asks GitHub whether a newer Mogar exists (the red dot on the gear).
    LaunchedEffect(Unit) { Updates.checkDaily(context) }

    // Arriving from the "ready to install" notification: hand the file straight to Android's
    // installer, which is the one tap nobody can take for them. Anything not in place yet (the
    // download gone, or "Install unknown apps" never granted) falls back to Settings, where the
    // update row already walks the whole thing through rather than failing silently.
    LaunchedEffect(AutoUpdate.installRequested) {
        if (!AutoUpdate.installRequested) return@LaunchedEffect
        AutoUpdate.installRequested = false
        val release = Updates.newer
        if (release != null && Updates.isReady(context, release) && Updates.canInstall(context)) {
            Updates.install(context, release)
        } else {
            showSettings = true
        }
    }

    // Recheck every 30 seconds, so a dot goes hollow even when no new update arrives.
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(30_000)
        }
    }

    val askBackground = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { startSharing() }

    val askNotifications = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        if (isGranted(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION)) startSharing()
        else explainBackground = true
    }

    // Once location is allowed and switched on: notifications, then "Allow all the time", then start sharing.
    fun startSharingSteps() {
        if (!Family.isSharing(context)) return
        when {
            Build.VERSION.SDK_INT >= 33 && !isGranted(context, Manifest.permission.POST_NOTIFICATIONS) ->
                askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            !isGranted(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) -> explainBackground = true
            else -> startSharing()
        }
    }

    // The pill, as one move for the tap on the pill and the tap on a sharing reminder, so the two
    // cannot drift apart. Off is theirs to give and takes effect at once. On is a request: it cannot
    // be on unless the phone will report a position, so it asks first and the answer decides (see
    // onLocationSettled). Nothing is committed here for on.
    fun setPill(on: Boolean, label: String? = null) {
        if (on) {
            pendingLabel = label?.trim()?.ifBlank { null }
            pillWantsOn = true
            locationAsk++
        } else {
            pendingLabel = null
            Family.setSharing(context, false)
            ShareService.stop(context)
            notice = context.getString(R.string.sharing_notice_off)
        }
    }

    // Arriving from a sharing reminder: do what it asked, unless the pill already is that way (it
    // may have been flipped by hand since the reminder was posted), and then just say so.
    LaunchedEffect(ReminderTap.asked) {
        val asked = ReminderTap.asked ?: return@LaunchedEffect
        ReminderTap.asked = null
        val on = asked.action == ReminderAction.ON
        if (SharingReminders.alreadyAs(on, context)) {
            notice = context.getString(if (on) R.string.reminder_already_on else R.string.reminder_already_off)
        } else {
            setPill(on, if (on) asked.label else null)
        }
    }

    // Everyone on the screens: you first, then the family in a fixed order.
    // The fallback is what my own screens show before any location of mine has been sent: the
    // family record of mine may not exist yet, so me is null then. It reads the picture
    // from this phone's own copy, which is what my dot on the map already did — without it, the
    // profile page lost my picture whenever my location was off (M's question, 2026-10-11).
    val myPartner = members.filter { me?.personId != null && it.personId == me?.personId }
        .minByOrNull { it.pairedAtMillis ?: -1L }
    val meNow = (me ?: Member(
        uid = myUid ?: "me",
        name = Family.savedName(context) ?: context.getString(R.string.you),
        lat = null,
        lng = null,
        battery = null,
        updatedAtMillis = null,
        sharing = sharing,
        photo = Family.savedPhoto(context),
        phone = Family.savedPhone(context),
    )).let { mine ->
        mine.copy(
            sharing = sharing,
            photo = mine.photo ?: myPartner?.photo,
            phone = mine.phone ?: myPartner?.phone,
        )
    }
    val personColors = PersonColors.assign(members.map { it.uid } + listOfNotNull(myUid))
    val youPerson = Person(meNow, isYou = true, youLabel = context.getString(R.string.you))
    val people = listOf(youPerson) +
        members.sortedBy { it.name.lowercase() }.map { Person(it, isYou = false, color = personColors.getValue(it.uid)) }

    // The map, edge markers and bottom strip draw one entry per person, not one per phone (see profileMembers).
    val shown = profileMembers(members, me?.personId, now)
    val shownPeople = shown.sortedBy { it.name.lowercase() }.map { Person(it, isYou = false, color = personColors.getValue(it.uid)) }
    val mergedPeople = listOf(youPerson) + shownPeople

    // Where each member's dot sits on screen, and the screen's size, for the edge markers.
    // Held as State, not read here, so a camera frame redraws the edge markers and not this whole screen.
    val dotPoints = remember { mutableStateOf(emptyList<MapSpot>()) }
    var screenSize by remember { mutableStateOf(IntSize.Zero) }

    val editingPlace = editingPlaceId?.let { id -> places.firstOrNull { it.id == id } }
    val draftPlace = if (showPlaceEditor) {
        FamilyPlace(
            id = editingPlaceId ?: "__draft__",
            name = draftName.trim().ifEmpty { context.getString(R.string.place_new_title) },
            lat = draftLat,
            lng = draftLng,
            radiusMeters = draftRadius,
            iconKey = draftIconKey,
            colorHex = draftColorHex,
            notify = draftNotify,
            createdByUid = editingPlace?.createdByUid ?: (myUid ?: "me"),
            createdByPersonId = editingPlace?.createdByPersonId ?: me?.personId,
            createdByName = editingPlace?.createdByName ?: Family.savedName(context),
        )
    } else null

    fun openNewPlaceEditor(spot: LatLng) {
        showList = false
        selectedUid = null
        selectedPlaceId = null
        editingPlaceId = null
        draftName = ""
        draftIconKey = PlaceIcon.HOME.key
        draftColorHex = PlaceSwatch.SLATE.hex
        draftNotify = true
        draftRadius = Places.RADIUS_DEFAULT
        draftLat = spot.latitude
        draftLng = spot.longitude
        placeSaveError = null
        confirmDiscardPlace = false
        showPlaceEditor = true
        editorOpenTick++
    }

    fun openEditPlaceEditor(place: FamilyPlace) {
        showList = false
        selectedUid = null
        selectedPlaceId = place.id
        editingPlaceId = place.id
        draftName = place.name
        draftIconKey = place.icon.key
        draftColorHex = place.swatch.hex
        draftNotify = place.notify
        draftRadius = place.radiusMeters
        draftLat = place.lat
        draftLng = place.lng
        placeSaveError = null
        confirmDiscardPlace = false
        showPlaceEditor = true
        editorOpenTick++
    }

    fun startAddingPlace() {
        val fallback = whereAmI(null, me)
        val spot = if (!zoomedIn && fallback != null) fallback else crosshairTarget()
        openNewPlaceEditor(spot)
    }

    fun hasDraftChanges(): Boolean {
        val base = editingPlace
        return if (base == null) {
            draftName.isNotEmpty() ||
                draftIconKey != PlaceIcon.HOME.key ||
                !draftColorHex.equals(PlaceSwatch.SLATE.hex, ignoreCase = true) ||
                !draftNotify ||
                draftRadius != Places.RADIUS_DEFAULT
        } else {
            draftName != base.name ||
                draftIconKey != base.icon.key ||
                !draftColorHex.equals(base.swatch.hex, ignoreCase = true) ||
                draftNotify != base.notify ||
                draftRadius != base.radiusMeters ||
                draftLat != base.lat ||
                draftLng != base.lng
        }
    }

    fun requestCloseEditor() {
        if (savingPlace) return
        if (hasDraftChanges()) confirmDiscardPlace = true else {
            showPlaceEditor = false
            editingPlaceId = null
            placeSaveError = null
        }
    }

    Box(modifier = Modifier.fillMaxSize().onSizeChanged { screenSize = it }) {
        FamilyMap(
            members = shown,
            membersLoaded = membersLoaded,
            places = places,
            selectedPlaceId = selectedPlaceId,
            draftPlace = draftPlace,
            editorOpenTick = editorOpenTick,
            onMoveDraftPlace = { point ->
                draftLat = point.latitude
                draftLng = point.longitude
            },
            onPlaceOccupantsChanged = { placeOccupantCounts = it },
            colors = personColors,
            onProjected = { dotPoints.value = it },
            me = me,
            now = now,
            sharing = sharing,
            selectedUid = selectedUid,
            paddingTop = topHeight,
            paddingBottom = { bottomHeight },
            onNotice = { notice = it },
            fitRequest = fitRequest,
            cardDismissed = cardDismissed,
            weatherZoomAsk = weatherZoomAsk,
            locationAsk = locationAsk,
            // What the phone answered about reporting a position, either when Mogar opened or
            // because the pill was tapped on. This is the one place the two switches are tied
            // together: the pill is never on while the phone would refuse.
            onLocationSettled = { allowed ->
                val asked = pillWantsOn
                val label = pendingLabel
                pillWantsOn = false
                pendingLabel = null
                when {
                    // They asked for it. The phone agreed, so honour it.
                    allowed && asked -> {
                        Family.setSharing(context, true, label)
                        startSharingSteps()
                        notice = context.getString(R.string.sharing_notice_on)
                    }
                    // Nobody asked; the phone can report again and Mogar was what switched
                    // sharing off, so put back what they last chose and say it is back.
                    allowed -> {
                        if (Family.resumeAfterPhone(context)) {
                            notice = context.getString(R.string.sharing_notice_resumed)
                        }
                        startSharingSteps()
                    }
                    // Refused. Sharing goes off, or stays off with their wish recorded, and the
                    // notice is the only thing that says the phone is the reason.
                    else -> {
                        Family.pauseForPhone(context, wantedOn = asked, label = label)
                        notice = context.getString(R.string.sharing_notice_phone_off)
                    }
                }
            },
            // A tap on empty map (uid null) closes whatever the panel shows.
            onDotTapped = { uid ->
                showList = false
                if (uid != null) selectedPlaceId = null
                selectedUid = uid
            },
            onPlaceTapped = { placeId ->
                showList = false
                selectedUid = null
                selectedPlaceId = placeId
            },
            onLongPressPlace = { point ->
                openNewPlaceEditor(point)
            },
            people = mergedPeople,
            onGroupPick = {
                showList = false
                selectedPlaceId = null
                selectedUid = it
            },
            onZoomedIn = { zoomedIn = true },
            onRested = { lookingAt = it },
            onCrosshairReaderReady = { crosshairTarget = it },
            // Family whose dots are off the visible map, pinned to its edge and pointing at them.
            // Drawn inside the map's layer so a group's bubble can sit above them.
            edgeMarkers = { openGroup ->
                EdgeLayer(
                    people = shownPeople,
                    now = now,
                    spots = dotPoints,
                    area = Rect(0f, topHeight.toFloat(), screenSize.width.toFloat(), (screenSize.height - bottomHeight).toFloat()),
                    screen = Rect(0f, 0f, screenSize.width.toFloat(), screenSize.height.toFloat()),
                    onPick = {
                        showList = false
                        selectedUid = it
                    },
                    onGroup = openGroup,
                )
            },
        )

        // Bottom: the family box on the screen's bottom edge, or in its place the panel: the
        // person's card while someone is picked, the list after See all. Opening one slides the
        // family box down and the panel up into the same spot, together; closing slides them back
        // (M's call, 2026-09-26, replacing the panel that rose out of the box). The panel keeps
        // showing the last picked person while it slides away.
        val selected = shownPeople.find { it.uid == selectedUid } ?: people.find { it.uid == selectedUid }
        val selectedPlace = places.find { it.id == selectedPlaceId }
        val allMembers = members + listOfNotNull(me)
        var shown by remember { mutableStateOf<Person?>(null) }
        var shownPlace by remember { mutableStateOf<FamilyPlace?>(null) }
        if (selected != null) {
            shown = selected
            zoomedIn = true
        }
        if (selectedPlace != null) {
            shownPlace = selectedPlace
            zoomedIn = true
        }
        val panelOpen = showPlaceEditor || showList || selected != null || selectedPlace != null
        fun closePanel() {
            if (showPlaceEditor) {
                requestCloseEditor()
                return
            }
            if (selectedUid != null && !showList) cardDismissed++
            showList = false
            selectedUid = null
            selectedPlaceId = null
        }
        BackHandler(enabled = panelOpen) { closePanel() }

        val familyRowScroll = rememberLazyListState() // kept while the box is away, for big families
        Box(modifier = Modifier.align(Alignment.BottomCenter).onSizeChanged { bottomHeight = it.height }) {
            AnimatedVisibility(
                visible = !panelOpen,
                enter = slideInVertically(tween(300)) { it },
                exit = slideOutVertically(tween(300)) { it },
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                FamilyRow(
                    people = mergedPeople,
                    now = now,
                    scroll = familyRowScroll,
                    onPick = {
                        showList = false
                        selectedPlaceId = null
                        selectedUid = it
                    },
                    onSeeAll = {
                        selectedUid = null
                        selectedPlaceId = null
                        showList = true
                    },
                    onAddPlace = ::startAddingPlace,
                )
            }
            AnimatedVisibility(
                visible = panelOpen,
                enter = slideInVertically(tween(300)) { it },
                exit = slideOutVertically(tween(300)) { it },
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                val panelMode = when {
                    showPlaceEditor -> "editPlace"
                    showList -> "list"
                    selectedPlace != null -> "place"
                    else -> "person"
                }
                BottomPanel(onClose = { closePanel() }) {
                    Crossfade(targetState = panelMode, label = "panel", modifier = Modifier.fillMaxWidth()) { mode ->
                        when (mode) {
                            "editPlace" -> PlaceEditorSheet(
                                isEditing = editingPlaceId != null,
                                name = draftName,
                                onNameChange = { draftName = it; placeSaveError = null },
                                iconKey = draftIconKey,
                                onIconChange = { draftIconKey = it },
                                colorHex = draftColorHex,
                                onColorChange = { draftColorHex = it },
                                notify = draftNotify,
                                onNotifyChange = { draftNotify = it },
                                radius = draftRadius,
                                onRadiusChange = { draftRadius = it },
                                saving = savingPlace,
                                errorText = placeSaveError,
                                onCancel = ::requestCloseEditor,
                                onSave = {
                                    savingPlace = true
                                    placeSaveError = null
                                    uiScope.launch {
                                        runCatching {
                                            Places.save(
                                                context = context,
                                                id = editingPlaceId,
                                                name = draftName,
                                                lat = draftLat,
                                                lng = draftLng,
                                                radiusMeters = draftRadius,
                                                iconKey = draftIconKey,
                                                colorHex = draftColorHex,
                                                notify = draftNotify,
                                            )
                                        }.onSuccess { savedId ->
                                            savingPlace = false
                                            showPlaceEditor = false
                                            editingPlaceId = null
                                            selectedUid = null
                                            selectedPlaceId = savedId
                                        }.onFailure {
                                            savingPlace = false
                                            placeSaveError = context.getString(R.string.something_wrong_connection)
                                        }
                                    }
                                },
                            )
                            "list" -> Box(modifier = Modifier.height(listPanelHeight())) {
                                FamilyList(
                                    people = people,
                                    now = now,
                                    places = places,
                                    myUid = myUid,
                                    myPersonId = me?.personId,
                                    members = allMembers,
                                    onPick = {
                                        showList = false
                                        selectedPlaceId = null
                                        selectedUid = it
                                    },
                                    onPickPlace = { placeId ->
                                        showList = false
                                        selectedUid = null
                                        selectedPlaceId = placeId
                                    },
                                    onAddPlace = ::startAddingPlace,
                                    onClose = { showList = false },
                                )
                            }
                            "place" -> shownPlace?.let { place ->
                                val isMine = place.isMine(myUid, me?.personId, allMembers)
                                PlaceCard(
                                    place = place,
                                    isMine = isMine,
                                    makerName = place.makerName(allMembers, myUid, me?.personId),
                                    occupantCount = placeOccupantCounts[place.id] ?: 0,
                                    onEdit = { openEditPlaceEditor(place) },
                                    onDeleted = { selectedPlaceId = null },
                                    onClose = { closePanel() },
                                )
                            }
                            else -> shown?.let { MemberCard(person = it, now = now, onClose = { closePanel() }) }
                        }
                    }
                }
            }
        }

        // Top: the family card, and Show everyone under it while someone is picked.
        Column(modifier = Modifier.align(Alignment.TopCenter)) {
            Box(modifier = Modifier.onSizeChanged { topHeight = it.height }) {
                FamilyStrip(
                    code = code,
                    familyName = familyName,
                    memberCount = mergedPeople.size,
                    sharing = sharing,
                    onToggle = { setPill(!sharing) },
                    needsAttention = Updates.newer != null || !KeepRunning.allDone,
                    weatherOn = Rain.on,
                    onWeather = {
                        if (!Rain.on) weatherZoomAsk++
                        Rain.set(context, !Rain.on)
                    },
                    onSettings = { showSettings = true },
                    onFamily = { showFamilyPage = true },
                )
            }
            AnimatedVisibility(visible = showPlaceEditor) {
                PlaceMoveHintPill(modifier = Modifier.padding(top = 10.dp))
            }
            AnimatedVisibility(visible = zoomedIn && !showPlaceEditor) {
                ShowEveryoneButton(
                    onClick = {
                        selectedUid = null
                        selectedPlaceId = null
                        zoomedIn = false
                        fitRequest++
                    },
                    modifier = Modifier.padding(start = 12.dp, top = 12.dp),
                )
            }
        }

        // Just under the top card, inset from its edges.
        WeatherBar(
            loading = weatherBar,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = with(androidx.compose.ui.platform.LocalDensity.current) { topHeight.toDp() } + 6.dp)
                .padding(horizontal = 24.dp),
        )

        SharingNotice(text = notice, modifier = Modifier.align(Alignment.Center))

        if (showFamilyPage) {
            BackHandler { showFamilyPage = false }
            FamilyPage(
                code = Family.joinCode(context) ?: code,
                isCreator = familyCreator != null && familyCreator == myUid,
                people = people,
                now = now,
                onBack = { showFamilyPage = false },
                onPick = {
                    showFamilyPage = false
                    selectedUid = it
                },
                onLeft = {
                    FamilySharingNotifier.clear(context)
                    PlaceArrivalNotifier.clear(context)
                    showFamilyPage = false
                    onLeft()
                },
            )
        }

        if (showSettings) {
            BackHandler { showSettings = false }
            SettingsScreen(
                onBack = { showSettings = false },
                onKeepRunning = { showKeepRunning = true },
                onTutorial = { showTutorial = true },
                onGroupRadius = { showGroupRadius = true },
                reminderCount = reminderCount,
                onReminders = { showReminders = true },
            )
        }

        if (showReminders) {
            BackHandler { showReminders = false }
            RemindersScreen(onBack = { showReminders = false })
        }

        if (showGroupRadius) {
            val lat = me?.lat
            val lng = me?.lng
            GroupRadiusDialog(
                current = GroupRadius.meters,
                here = if (lat != null && lng != null) LatLng(lat, lng) else null,
                lookingAt = lookingAt,
                sharing = sharing,
                onSave = {
                    GroupRadius.set(context, it)
                    showGroupRadius = false
                },
                onClose = { showGroupRadius = false },
            )
        }

        if (confirmDiscardPlace) {
            AlertDialog(
                onDismissRequest = { confirmDiscardPlace = false },
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = MaterialTheme.shapes.extraLarge,
                title = { Text(stringResource(R.string.group_radius_discard_title)) },
                text = { Text(stringResource(R.string.place_discard_text)) },
                confirmButton = {
                    TextButton(onClick = {
                        confirmDiscardPlace = false
                        showPlaceEditor = false
                        editingPlaceId = null
                        placeSaveError = null
                    }) { Text(stringResource(R.string.group_radius_discard)) }
                },
                dismissButton = {
                    TextButton(onClick = { confirmDiscardPlace = false }) {
                        Text(stringResource(R.string.group_radius_keep))
                    }
                },
            )
        }

        if (showKeepRunning) {
            BackHandler { showKeepRunning = false }
            KeepRunningScreen(onDone = { showKeepRunning = false })
        }

        // The short tour: once after setup, after the Keep running steps; again from Settings.
        if (showTutorial && !showKeepRunning && !explainBackground && !showConsent) {
            val close = { showTutorial = false; Tutorial.markSeen(context) }
            BackHandler(onBack = close)
            TutorialScreen(onDone = close)
        }
    }

    // Asked once, ahead of What's new and the tour, so it isn't buried under them. Nothing is sent
    // until it's answered, so there is no back key and no tapping outside.
    if (showConsent) {
        ConsentDialog(onAnswered = { showConsent = false })
    }

    // Whether the map is what shows under the status bar: no full-screen page over it. Boxes
    // (consent, What's new, the radius window) leave the map showing round them, so they count as map.
    val tourShowing = showTutorial && !showKeepRunning && !explainBackground && !showConsent
    val mapOnTop = !showFamilyPage && !showSettings && !showReminders && !showKeepRunning && !tourShowing
    DisposableEffect(mapOnTop) {
        StatusBarOverMap.active = mapOnTop
        onDispose { StatusBarOverMap.active = false }
    }

    // After an update, once the map itself is showing: never over another screen or box.
    if (showWhatsNew && !showSettings && !showKeepRunning && !showFamilyPage && !explainBackground && !showTutorial && !showConsent) {
        WhatsNewDialog(onClose = {
            showWhatsNew = false
            WhatsNew.markSeen(context)
        })
    }

    if (explainBackground) {
        // "Not now" still shares, but only after Mogar has been opened since the phone last restarted.
        AlertDialog(
            onDismissRequest = {
                explainBackground = false
                startSharing()
            },
            title = { Text(stringResource(R.string.background_title)) },
            text = {
                Text(stringResource(R.string.background_text))
            },
            confirmButton = {
                TextButton(onClick = {
                    explainBackground = false
                    askBackground.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                }) { Text(stringResource(R.string.continue_label)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    explainBackground = false
                    startSharing()
                }) { Text(stringResource(R.string.not_now)) }
            },
        )
    }
}

internal fun isGranted(context: Context, permission: String) =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

// Reads the dot positions here, in its own scope, so a camera frame redraws only the edge markers.
@Composable
private fun EdgeLayer(
    people: List<Person>, now: Long, spots: State<List<MapSpot>>, area: Rect, screen: Rect,
    onPick: (String) -> Unit, onGroup: (List<String>) -> Unit,
) = EdgeMarkers(people, now, spots.value, area, screen, onPick, onGroup)

// The floating top card, one row: family name and code on the left, then the Sharing pill, the
// weather switch and the gear. M's change from the handoff's two-row card (2026-09-25): it took too
// much map. The weather switch joined the three on the right on 2026-11-16, also his call -- there
// is room in the bar, and a control floating loose on the map "just feels off".
@Composable
fun FamilyStrip(
    code: String,
    familyName: String?,
    memberCount: Int,
    sharing: Boolean,
    weatherOn: Boolean,
    needsAttention: Boolean,
    onToggle: () -> Unit,
    onWeather: () -> Unit,
    onSettings: () -> Unit,
    onFamily: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme

    Surface(
        modifier = Modifier
            .statusBarsPadding()
            .padding(start = 12.dp, top = 12.dp, end = 12.dp)
            .fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = colors.surfaceContainerLowest,
        shadowElevation = 3.dp,
    ) {
        Row(
            modifier = Modifier.padding(start = 20.dp, top = 10.dp, end = 8.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // The name is the door to the family page, like a chat's header in Messenger.
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(MaterialTheme.shapes.small)
                    .clickable(onClick = onFamily)
                    .padding(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    Family.familyLabel(LocalContext.current, familyName),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (memberCount == 1) stringResource(R.string.member_one) else stringResource(R.string.members_n, memberCount),
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = MaterialTheme.typography.bodySmall.fontWeight),
                    color = colors.onSurfaceVariant,
                )
            }
            Box(
                modifier = Modifier
                    .padding(horizontal = 6.dp)
                    .width(1.dp)
                    .height(28.dp)
                    .background(colors.outlineVariant),
            )
            SharingDot(sharing = sharing, onToggle = onToggle)
            // Between the two on purpose: sharing stays first because it is the one that matters,
            // and the gear stays last because that is where a gear goes and it carries the badge.
            WeatherButton(on = weatherOn, onClick = onWeather)
            IconButton(onClick = onSettings, modifier = Modifier.size(48.dp)) {
                Box {
                    Icon(
                        Icons.Default.Settings,
                        contentDescription = stringResource(if (needsAttention) R.string.settings_needs_attention else R.string.settings),
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier.size(26.dp),
                    )
                    // The red dot on the gear's upper-right corner, while a newer Mogar exists or
                    // Keep Mogar running isn't finished. Inside Settings the dot sits on the row to act on.
                    if (needsAttention) {
                        UpdateDot(modifier = Modifier.align(Alignment.TopEnd).offset(x = 3.dp, y = (-3).dp))
                    }
                }
            }
        }
    }
}

// The sharing switch beside the gear: a location pin in a blue circle while sharing, grey with a
// slash through it when off. No label; the notice across the map says what just happened.
@Composable
fun SharingDot(sharing: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val sharingDescription = stringResource(if (sharing) R.string.sharing_state_on else R.string.sharing_state_off)
    Box(
        modifier = modifier
            .size(48.dp)
            .clip(CircleShape)
            .toggleable(value = sharing, role = Role.Switch, onValueChange = { onToggle() })
            .semantics { contentDescription = sharingDescription },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .background(if (sharing) colors.primary else MogarColors.Paused, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            // onPrimary is dark navy in the dark scheme, 3.3:1 on the grey; the off state gets its own white.
            val glyph = if (sharing) colors.onPrimary else MogarColors.OnPaused
            Icon(
                Icons.Default.LocationOn,
                contentDescription = null,
                tint = glyph,
                modifier = Modifier.size(22.dp),
            )
            if (!sharing) {
                val slash = glyph
                Canvas(modifier = Modifier.size(36.dp)) {
                    drawLine(
                        color = slash,
                        start = Offset(size.width * 0.22f, size.height * 0.22f),
                        end = Offset(size.width * 0.78f, size.height * 0.78f),
                        strokeWidth = 2.5.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
            }
        }
    }
}

// The notice across the map after a toggle: a white band from edge to edge, gone after a moment.
@Composable
fun SharingNotice(text: String?, modifier: Modifier = Modifier) {
    var shown by remember { mutableStateOf(text) }
    if (text != null) shown = text
    AnimatedVisibility(
        visible = text != null,
        enter = fadeIn(tween(120)),
        exit = fadeOut(tween(220)),
        modifier = modifier,
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLowest,
            shadowElevation = 4.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                shown ?: "",
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = MaterialTheme.typography.bodyMedium.fontWeight),
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 18.dp),
            )
        }
    }
}

// The weather switch, in the top card beside the sharing pill and the gear (M, 2026-11-16). It was
// briefly a floating circle on the map and he moved it here: there is room in the bar, and loose on
// the map it "just feels off". Drawn like the gear and not like the sharing pill -- a bare glyph,
// no filled disc -- deliberately: a second coloured circle would compete with the one control in
// this card that has to be readable without looking, which is whether the phone is still sharing.
// Blue while the weather is up, grey while it is not, the same on/off language as its neighbour.
@Composable
fun WeatherButton(on: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    // What a tap will do, not what is on screen: a switch with no label reads as nothing at all to
    // TalkBack, and the Settings row that used to carry the words is gone for good (M, 2026-11-16).
    val label = stringResource(if (on) R.string.weather_hide else R.string.weather_show)
    IconButton(
        onClick = onClick,
        modifier = modifier.size(48.dp).semantics { contentDescription = label },
    ) {
        WeatherGlyph(if (on) colors.primary else colors.onSurfaceVariant)
    }
}

// Drawn rather than imported: only material-icons-core is on the classpath and it has no cloud, and
// the app already draws its own glyphs (ExpandGlyph). Three circles for the top and one bar to flatten
// the base, then three slanted strokes falling off it. 26.dp to match the gear it sits next to, since
// the two are read as a pair.
//
// The drops are centred under the cloud (its body runs 0.155 to 0.845, centre 0.50) at an even 0.175
// apart, and lean `\` (M, 2026-11-23). The first cut sat them 0.02 right of centre and leaned them `/`.
//
// The rain is what makes it a weather icon (M, 2026-11-16): a bare cloud "just feels like some kind
// of saving feature", which is exactly right -- an outline cloud on its own is the upload glyph every
// other app uses, and nothing about it says sky. The drops are also the honest picture of what the
// layer actually draws, which is cloud top plus rain radar. They slant because upright strokes under
// a cloud read as a barcode; a slant reads as falling.
@Composable
fun WeatherGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(26.dp)) {
        val w = size.width
        val h = size.height
        // The cloud, squeezed into the top two thirds so the rain has somewhere to fall.
        drawCircle(color, radius = w * 0.155f, center = Offset(w * 0.31f, h * 0.40f))
        drawCircle(color, radius = w * 0.205f, center = Offset(w * 0.50f, h * 0.31f))
        drawCircle(color, radius = w * 0.145f, center = Offset(w * 0.70f, h * 0.41f))
        drawRoundRect(
            color,
            topLeft = Offset(w * 0.155f, h * 0.39f),
            size = Size(w * 0.69f, h * 0.17f),
            cornerRadius = CornerRadius(w * 0.085f, w * 0.085f),
        )
        // Three drops under it. Round caps, or at this size the ends read as cut wire.
        for (x in listOf(0.325f, 0.50f, 0.675f)) {
            // Upright (M, 2026-11-23). The lean was start x - 0.05 to end x + 0.05. Every drop is two
            // pieces, split at different heights so the three do not read as a barcode (M's own
            // sketch): the outer two are a dot over a long stroke, the middle one a long stroke over
            // a dot. A zero-length line with a round cap is a dot. Each cap runs half a stroke past
            // its end, so a gap of 0.14 between ends shows as about 0.055.
            val pieces = if (x == 0.50f) {
                listOf(0.680f to 0.790f, 0.929f to 0.930f)
            } else {
                listOf(0.680f to 0.682f, 0.820f to 0.930f)
            }
            for ((top, bottom) in pieces) {
                drawLine(
                    color,
                    start = Offset(w * x, h * top),
                    end = Offset(w * x, h * bottom),
                    strokeWidth = 2.2.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}

// The white pill under the top card while someone is picked. Spec: HANDOFF.md section 4, step 6.
@Composable
fun ShowEveryoneButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = CircleShape,
        color = colors.surfaceContainerLowest,
        shadowElevation = 3.dp,
    ) {
        Row(
            modifier = Modifier.heightIn(min = 48.dp).padding(start = 14.dp, end = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ExpandGlyph(colors.primary)
            Text(
                stringResource(R.string.show_everyone),
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = MaterialTheme.typography.labelLarge.fontWeight),
                color = colors.primary,
            )
        }
    }
}
