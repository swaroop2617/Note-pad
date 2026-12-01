package com.dailynotes.reminder

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.PowerManager
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

class SilentPingMessagingService : FirebaseMessagingService() {

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)

        // Only react to our silent data-only ping; never post a visual notification
        if (message.data["type"] == "missing_you") {
            playUniqueSoundSilently()
        }
    }

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        val prefs = PrefsManager(applicationContext)
        val pairId = prefs.pairId ?: return
        val deviceId = prefs.getOrCreateDeviceId()

        val db = FirebaseFirestore.getInstance()
        val docRef = db.collection("pairs").document(pairId)
        docRef.get().addOnSuccessListener { snapshot ->
            if (!snapshot.exists()) return@addOnSuccessListener
            when (deviceId) {
                snapshot.getString("deviceAId") -> docRef.update("deviceAToken", token)
                snapshot.getString("deviceBId") -> docRef.update("deviceBToken", token)
            }
        }
    }

    private fun playUniqueSoundSilently() {
        val powerManager = getSystemService(POWER_SERVICE) as PowerManager
        val wakeLock = powerManager.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "DailyNotes::SilentChimeWakeLock"
        )
        wakeLock.acquire(10_000L)

        try {
            // Put your custom sound file at: app/src/main/res/raw/miss_you_chime.mp3
            val resId = resources.getIdentifier("miss_you_chime", "raw", packageName)
            if (resId == 0) {
                if (wakeLock.isHeld) wakeLock.release()
                return
            }

            val player = MediaPlayer.create(applicationContext, resId)
            if (player == null) {
                if (wakeLock.isHeld) wakeLock.release()
                return
            }

            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )

            player.setOnCompletionListener { mp ->
                mp.release()
                if (wakeLock.isHeld) wakeLock.release()
            }

            player.setOnErrorListener { mp, _, _ ->
                mp.release()
                if (wakeLock.isHeld) wakeLock.release()
                true
            }

            player.start()
        } catch (_: Exception) {
            if (wakeLock.isHeld) wakeLock.release()
        }
    }
}
