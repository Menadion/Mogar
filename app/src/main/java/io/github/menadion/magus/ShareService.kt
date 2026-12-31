package io.github.menadion.magus

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.firebase.firestore.ListenerRegistration

// Upload to Firebase every 5 minutes, even with the app closed (M's call, 2026-12-19 & 2026-12-23:
// keep 5-min background upload while sampling GPS locally every 15 s so the trail follows real
// road corners with zero extra Firestore writes; no distance filter on the request so stationary
// heartbeats keep the green dot alive).
private const val SHARE_EVERY_MS = 5 * 60_000L
private const val SAMPLE_EVERY_MS = 15_000L
private const val MIN_SAMPLE_MS = 10_000L

// The "sharing stopped, open Mogar" notice, its own channel so it can make a sound.
private const val STOPPED_CHANNEL_ID = "stopped"
private const val STOPPED_NOTIFICATION_ID = 3

// Keeps sending my location in the background. Android only allows this with a permanent notification,
// which doubles as the reminder that sharing is on.
class ShareService : Service() {
    private lateinit var client: FusedLocationProviderClient
    private var listening = false
    private var lastUploadElapsed = 0L
    private var locationSwitch: BroadcastReceiver? = null
    private var familyWatch: ListenerRegistration? = null
    private var placesWatch: ListenerRegistration? = null

    private val onLocation = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            // A fix already on its way when sharing went off lands here before this service is gone.
            // Recording it would put a point after the off mark and hide the stretch it stands for.
            if (!Family.isSharing(this@ShareService)) return
            for (loc in result.locations) {
                TrailStore.record(this@ShareService, loc)
            }
            val latest = result.lastLocation ?: return
            val enteredRing = PlaceArrivalNotifier.shouldSendImmediateOnRingEntry(latest)
            val elapsed = SystemClock.elapsedRealtime()
            if (enteredRing || lastUploadElapsed == 0L || elapsed - lastUploadElapsed >= SHARE_EVERY_MS) {
                lastUploadElapsed = elapsed
                Family.sendLocation(this@ShareService, latest)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        clearStoppedNotice(this)
        client = LocationServices.getFusedLocationProviderClient(this)
        // While this service is alive, sharing is on. If the phone's location is switched off
        // under it, no location ever arrives again and nothing above would notice: the requests
        // simply stop being answered. Switch sharing off instead, which also stops this service
        // and takes its "sharing your location" notification away with it.
        locationSwitch = PhoneLocation.watchSwitch(this) { canReport ->
            if (!canReport) Family.pauseForPhone(this)
        }
    }

    @SuppressLint("MissingPermission") // start() only runs this after checking the permission
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val fromReminder = intent?.getBooleanExtra(EXTRA_FROM_REMINDER, false) == true
        try {
            ServiceCompat.startForeground(
                this, FamilySharingNotifier.NOTIFICATION_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            )
        } catch (e: RuntimeException) {
            if (e !is SecurityException && e !is IllegalStateException) throw e
            // Android let the sharer start from the background (after a restart) but won't give it
            // location there: on Android 14+ that needs the battery exemption from 'Keep Mogar running'.
            // Or it won't let it run at all: restarting a sharer it had killed, on Android 12+, is a start
            // from the background, and that refusal is an IllegalStateException.
            // Don't crash; ask them to open Mogar, which starts it from the foreground.
            // A reminder tap had already switched sharing on: switch it back off, so the family never
            // sees a green dot that is not sending (M, 2026-12-02).
            if (fromReminder) Family.setSharing(this, false)
            showStoppedNotice(this)
            stopSelf()
            return START_NOT_STICKY
        }
        FamilySharingNotifier.onServiceStarted(this)
        if (familyWatch == null) {
            familyWatch = Family.listen(this) { list ->
                FamilySharingNotifier.onMembers(this, list)
            }
        }
        if (placesWatch == null) {
            placesWatch = Places.listen(this) {}
        }
        // No "it's on" for a reminder tap: the notification above is the proof, and a second one
        // saying the same thing was noise (M, 2026-12-02).
        if (!listening) {
            listening = true
            // True GPS while sharing is on: traces real streets locally and works out at sea with
            // no cell towers; uploads stay batched to SHARE_EVERY_MS. Stops when sharing turns off.
            val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, SAMPLE_EVERY_MS)
                .setMinUpdateIntervalMillis(MIN_SAMPLE_MS)
                .build()
            client.requestLocationUpdates(request, onLocation, Looper.getMainLooper())
            // Send one right away, so switching sharing on shows up without a 5-minute wait.
            client.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
                .addOnSuccessListener { location ->
                    location?.let {
                        // The updates asked for above may have sent one while this was on its way.
                        if (lastUploadElapsed != 0L) return@let
                        lastUploadElapsed = SystemClock.elapsedRealtime()
                        Family.sendLocation(this, it)
                    }
                }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        familyWatch?.remove()
        familyWatch = null
        placesWatch?.remove()
        placesWatch = null
        isRunning = false
        client.removeLocationUpdates(onLocation)
        locationSwitch?.let { runCatching { unregisterReceiver(it) } }
        locationSwitch = null
        FamilySharingNotifier.onServiceStopped(this)
        super.onDestroy()
    }

    private fun buildNotification(): Notification =
        FamilySharingNotifier.buildBarNotification(
            this,
            ownSharing = true,
            sharers = FamilySharingNotifier.latestSharers,
            ping = false,
        )!!

    companion object {
        private const val EXTRA_FROM_REMINDER = "fromReminder"

        // True while the background sharer is alive in this process.
        @Volatile var isRunning = false

        // True when the phone is in a family with sharing switched on, whether or not the sharer runs.
        fun wanted(context: Context): Boolean =
            Family.savedCode(context) != null && Family.isSharing(context)

        // Starts sharing if it's switched on and location is allowed. Safe to call more than once.
        // fromBackground: called with no screen open (after a restart), which needs "Allow all the time".
        // Returns whether the sharer was asked to start.
        // fromReminder: started by a reminder tap with no screen open. onStartCommand then posts the
        // "it's on" notice itself, once the start has really worked, or undoes the switch if not.
        fun start(context: Context, fromBackground: Boolean = false, fromReminder: Boolean = false): Boolean {
            if (!wanted(context)) return false
            if (!hasLocationPermission(context)) return false
            if (fromBackground && ContextCompat.checkSelfPermission(
                    context, Manifest.permission.ACCESS_BACKGROUND_LOCATION
                ) != PackageManager.PERMISSION_GRANTED
            ) return false
            // A phone with Mogar set to "Restricted" battery use refuses a background start outright.
            if (fromBackground && context.getSystemService(ActivityManager::class.java).isBackgroundRestricted) {
                return false
            }
            return try {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, ShareService::class.java).putExtra(EXTRA_FROM_REMINDER, fromReminder),
                )
                true
            } catch (e: IllegalStateException) {
                // Android 12+ throws ForegroundServiceStartNotAllowedException (an IllegalStateException)
                // when a background start is refused for a reason the check above didn't catch, such as
                // a vendor skin's own limits. Before this catch, the throw crashed the boot receiver.
                false
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, ShareService::class.java))
        }

        // "Sharing stopped. Open Mogar to turn it back on." Posted by the boot receiver when sharing was
        // on but couldn't be started from the background; opening the app starts it and clears this.
        fun showStoppedNotice(context: Context) {
            val app = context
            val manager = app.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(STOPPED_CHANNEL_ID, app.getString(R.string.channel_stopped), NotificationManager.IMPORTANCE_DEFAULT)
            )
            val openApp = PendingIntent.getActivity(
                app, 0, Intent(app, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
            )
            manager.notify(
                STOPPED_NOTIFICATION_ID,
                NotificationCompat.Builder(app, STOPPED_CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                    .setContentTitle(app.getString(R.string.sharing_stopped_title))
                    .setContentText(app.getString(R.string.sharing_stopped_text))
                    .setContentIntent(openApp)
                    .setAutoCancel(true)
                    .build()
            )
        }

        fun clearStoppedNotice(context: Context) {
            context.getSystemService(NotificationManager::class.java).cancel(STOPPED_NOTIFICATION_ID)
        }

        private fun hasLocationPermission(context: Context) =
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
    }
}
