package io.github.menadion.magus

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

// The "Turn off" button on the sharing bar (M, 2026-12-16). Off needs no screen, as with the
// reminder's off (SharingReminders.tapInPlace): it switches sharing off and stops the sharer, which
// takes its bar away (or leaves the family-only bar if others are sharing). No extra notice: the bar
// changing is the proof. A receiver and not an activity, because nothing here opens a screen.
// Not exported: only Mogar's own notification reaches it.
class SharingOffReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (Family.savedCode(context) != null && Family.isSharing(context)) {
            Family.setSharing(context, false)
        }
        ShareService.stop(context)
    }
}
