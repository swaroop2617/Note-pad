package com.dailynotes.reminder

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import com.dailynotes.reminder.databinding.ActivityMainBinding
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.messaging.FirebaseMessaging
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: PrefsManager
    private val db by lazy { FirebaseFirestore.getInstance() }

    private var pairListener: ListenerRegistration? = null
    private lateinit var notesAdapter: NotesAdapter
    private val notesList = mutableListOf<NoteItem>()

    companion object {
        // Prevent accidental double-triggers if user reopens within 30 seconds
        private const val PING_COOLDOWN_MS = 30_000L

        // Live Vercel endpoint for silent background pings
        private const val VERCEL_PING_URL = "https://notepad-vercel-backend.vercel.app/api/ping"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefs = PrefsManager(this)

        if (prefs.isPaired) {
            showDisguisedNotesUi()
        } else {
            showOneTimeSetupUi()
        }
    }

    override fun onStart() {
        super.onStart()
        // Automatically send the silent "missing you" signal whenever the app is opened
        if (prefs.isPaired) {
            sendOpenPingIfCooldownElapsed()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        pairListener?.remove()
    }

    // -------------------------------------------------------------------------
    // 1. ONE-TIME SETUP & PAIRING
    // -------------------------------------------------------------------------

    private fun showOneTimeSetupUi() {
        binding.setupContainer.visibility = View.VISIBLE
        binding.notesContainer.visibility = View.GONE

        binding.btnCreateCode.setOnClickListener {
            createPairRoom()
        }

        binding.btnJoinCode.setOnClickListener {
            val code = binding.etJoinCode.text.toString().trim().uppercase()
            if (code.length != 6) {
                binding.tvSetupStatus.text = "Please enter a 6-character code."
                return@setOnClickListener
            }
            joinPairRoom(code)
        }
    }

    private fun createPairRoom() {
        binding.tvSetupStatus.text = "Generating code..."
        FirebaseMessaging.getInstance().token.addOnSuccessListener { token ->
            val code = UUID.randomUUID().toString().substring(0, 6).uppercase()
            val deviceId = prefs.getOrCreateDeviceId()

            val data = hashMapOf(
                "code" to code,
                "deviceAId" to deviceId,
                "deviceAToken" to token,
                "deviceBId" to null,
                "deviceBToken" to null
            )

            db.collection("pairs").document(code).set(data)
                .addOnSuccessListener {
                    binding.tvGeneratedCode.text = code
                    binding.tvGeneratedCode.visibility = View.VISIBLE
                    binding.tvSetupStatus.text = "Share this code with your friend. Waiting..."
                    listenForPartnerJoin(code)
                }
                .addOnFailureListener { e ->
                    binding.tvSetupStatus.text = "Error: ${e.localizedMessage}"
                }
        }
    }

    private fun listenForPartnerJoin(code: String) {
        pairListener?.remove()
        pairListener = db.collection("pairs").document(code)
            .addSnapshotListener { snapshot, _ ->
                val bToken = snapshot?.getString("deviceBToken")
                if (!bToken.isNullOrBlank()) {
                    pairListener?.remove()
                    completePairing(code)
                }
            }
    }

    private fun joinPairRoom(code: String) {
        binding.tvSetupStatus.text = "Linking..."
        FirebaseMessaging.getInstance().token.addOnSuccessListener { token ->
            val deviceId = prefs.getOrCreateDeviceId()
            val docRef = db.collection("pairs").document(code)

            docRef.get().addOnSuccessListener { snapshot ->
                if (!snapshot.exists()) {
                    binding.tvSetupStatus.text = "Code not found."
                    return@addOnSuccessListener
                }
                if (!snapshot.getString("deviceBToken").isNullOrBlank()) {
                    binding.tvSetupStatus.text = "Code already used."
                    return@addOnSuccessListener
                }

                docRef.update(
                    mapOf(
                        "deviceBId" to deviceId,
                        "deviceBToken" to token
                    )
                ).addOnSuccessListener {
                    completePairing(code)
                }.addOnFailureListener { e ->
                    binding.tvSetupStatus.text = "Error: ${e.localizedMessage}"
                }
            }
        }
    }

    private fun completePairing(pairCode: String) {
        prefs.pairId = pairCode
        prefs.isPaired = true
        requestBatteryOptimizationExemption()
        showDisguisedNotesUi()
    }

    @SuppressLint("BatteryLife")
    private fun requestBatteryOptimizationExemption() {
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        if (!pm.isIgnoringBatteryOptimizations(packageName)) {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        }
    }

    // -------------------------------------------------------------------------
    // 2. DISGUISED DAILY NOTES UI (ALL LAUNCHES AFTER PAIRING)
    // -------------------------------------------------------------------------

    private fun showDisguisedNotesUi() {
        binding.setupContainer.visibility = View.GONE
        binding.notesContainer.visibility = View.VISIBLE

        notesList.clear()
        notesList.addAll(prefs.loadNotes())

        notesAdapter = NotesAdapter(notesList) {
            prefs.saveNotes(notesList)
        }

        binding.rvNotes.layoutManager = LinearLayoutManager(this)
        binding.rvNotes.adapter = notesAdapter

        binding.btnAddNote.setOnClickListener {
            val text = binding.etNewNote.text.toString().trim()
            if (text.isNotEmpty()) {
                notesList.add(0, NoteItem(UUID.randomUUID().toString(), text, false))
                notesAdapter.notifyItemInserted(0)
                binding.rvNotes.scrollToPosition(0)
                binding.etNewNote.text.clear()
                prefs.saveNotes(notesList)
            }
        }

        // Discreet hidden menu on long-press of the header (only if you ever need to reset)
        binding.tvAppHeader.setOnLongClickListener {
            showHiddenDiagnosticsDialog()
            true
        }
    }

    private fun showHiddenDiagnosticsDialog() {
        AlertDialog.Builder(this)
            .setTitle("Sync Status")
            .setMessage("Sync ID: ${prefs.pairId ?: "None"}\nBackground audio: Active")
            .setPositiveButton("Close", null)
            .setNeutralButton("Reset Sync") { _, _ ->
                prefs.clearPairing()
                recreate()
            }
            .show()
    }

    // -------------------------------------------------------------------------
    // 3. SILENT PING ON APP OPEN
    // -------------------------------------------------------------------------

    private fun sendOpenPingIfCooldownElapsed() {
        val now = System.currentTimeMillis()
        if (now - prefs.lastPingMs < PING_COOLDOWN_MS) return

        val pairId = prefs.pairId ?: return
        val deviceId = prefs.getOrCreateDeviceId()
        prefs.lastPingMs = now

        Thread {
            try {
                val url = URL(VERCEL_PING_URL)
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    setRequestProperty("Content-Type", "application/json")
                    connectTimeout = 10_000
                    readTimeout = 10_000
                    doOutput = true
                }
                val body = JSONObject().apply {
                    put("pairId", pairId)
                    put("senderId", deviceId)
                }.toString()

                OutputStreamWriter(conn.outputStream).use { it.write(body) }
                conn.responseCode // trigger request
                conn.disconnect()
            } catch (_: Exception) {
                // Fail silently so nothing ever appears on screen
            }
        }.start()
    }
}
