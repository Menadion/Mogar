package io.github.menadion.magus

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

// Clearing the records of phones that uninstalled without tapping Leave (M's calls, 2026-12-08).
//
// Why: Android runs no code on uninstall, so such a phone's member record stayed forever: a hollow
// dot on the family's map, and a family that Family.leave never sees as empty. Firestore's own TTL
// would do this on the server, but its deletes need billing and the project is on the free plan.
//
// How: every write a phone makes to its own record carries seenAt, stamped by the server
// (Family.stamp). A daily job writes one even when nothing else does, so a phone with sharing off
// still checks in; "expired" therefore means "not installed", not "not opened". Once a record has
// gone EXPIRE_DAYS without a check-in, whichever family member next has the map open deletes it, and
// firestore.rules refuses that delete unless the server agrees it is that old. A record with no
// seenAt at all (a phone still on 0.15.3 or older) is never deleted this way.
object Expiry {
    // Keep in step with the 14 in firestore.rules' members delete rule. The rule is what decides;
    // this only decides when the app tries.
    const val EXPIRE_DAYS = 14L
    const val SEEN_AT = "seenAt"
    private const val DAY_MS = 24L * 60 * 60 * 1000
    private const val WORK = "mogar-seen"

    // True when a record last checked in more than EXPIRE_DAYS ago. No seenAt means an older app
    // wrote it, and those are left alone.
    fun isExpired(seenAtMillis: Long?, nowMillis: Long): Boolean =
        seenAtMillis != null && nowMillis - seenAtMillis > EXPIRE_DAYS * DAY_MS

    // KEEP, so reopening the app does not restart the day's clock (the same as AutoUpdate).
    fun schedule(context: Context) {
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK,
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<SeenWorker>(1, TimeUnit.DAYS)
                .setConstraints(
                    Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build(),
                )
                .build(),
        )
    }
}

// One daily check-in. Returns success even when it failed: the next run is a day away and the
// window is fourteen, so backing off would only delay it.
class SeenWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        runCatching { Family.refresh(applicationContext) }
            .onFailure { Log.w("Mogar", "daily check-in failed", it) }
        return Result.success()
    }
}
