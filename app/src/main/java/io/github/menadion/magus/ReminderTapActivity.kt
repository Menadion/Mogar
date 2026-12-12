package io.github.menadion.magus

import android.app.Activity
import android.content.Intent
import android.os.Bundle

// What a sharing reminder's notification opens (M, 2026-11-30). It shows nothing: it decides, then
// finishes. If the tap can be carried out without a screen, it is, and Mogar never opens. If not
// (see SharingReminders.tapInPlace), it hands the tap to MainActivity exactly as a reminder always
// did. A notification's tap may start an activity but a receiver or service may not, which is why
// this is an activity and not a receiver.
class ReminderTapActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val word = intent.getStringExtra(SharingReminders.EXTRA_ACTION)
        val label = intent.getStringExtra(SharingReminders.EXTRA_LABEL)?.trim()?.ifBlank { null }
        val action = if (word == "on") ReminderAction.ON else ReminderAction.OFF
        if (!SharingReminders.tapInPlace(this, action, label)) {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    .putExtra(SharingReminders.EXTRA_ACTION, word)
                    .apply { if (label != null) putExtra(SharingReminders.EXTRA_LABEL, label) },
            )
        }
        finish()
    }
}
