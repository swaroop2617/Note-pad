package com.dailynotes.reminder

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.CountDownTimer
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import com.dailynotes.reminder.databinding.ActivityMainBinding
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import com.google.firebase.messaging.FirebaseMessaging
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class MainActivity : AppCompatActivity() {

    private enum class NoteFilter { ALL, PENDING, COMPLETED }

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: PrefsManager
    private val db by lazy { FirebaseFirestore.getInstance() }

    private var pairListener: ListenerRegistration? = null
    private var notesListener: ListenerRegistration? = null
    private var cooldownTimer: CountDownTimer? = null
    private var isAppVisible = false
    private var seededInitialDefaults = false
    private var currentFilter = NoteFilter.ALL

    private lateinit var notesAdapter: NotesAdapter
    private val allNotes = mutableListOf<NoteItem>()
    private val displayedNotes = mutableListOf<NoteItem>()

    companion object {
        // Prevent accidental double-triggers if user reopens within 20 seconds
        private const val PING_COOLDOWN_MS = 20_000L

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

    override fun onResume() {
        super.onResume()
        isAppVisible = true
        if (prefs.isPaired) {
            markPartnerNotesAsSeen()
            startCooldownCountdownIfNeeded()
        }
    }

    override fun onPause() {
        super.onPause()
        isAppVisible = false
        cooldownTimer?.cancel()
    }

    override fun onDestroy() {
        super.onDestroy()
        pairListener?.remove()
        notesListener?.remove()
        cooldownTimer?.cancel()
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
    // 2. DISGUISED DAILY NOTES UI (REAL-TIME SHARED CHECKLIST + AUTO-SEEN)
    // -------------------------------------------------------------------------

    private fun showDisguisedNotesUi() {
        binding.setupContainer.visibility = View.GONE
        binding.notesContainer.visibility = View.VISIBLE

        val dateFormat = SimpleDateFormat("EEEE, MMM d", Locale.getDefault())
        binding.tvDateSubtitle.text = "${dateFormat.format(Date())} • Personal planner"

        notesAdapter = NotesAdapter(
            items = displayedNotes,
            onToggle = { item, isChecked ->
                val pairId = prefs.pairId ?: return@NotesAdapter
                allNotes.find { it.id == item.id }?.done = isChecked
                updateProgressUi()
                db.collection("pairs").document(pairId)
                    .collection("notes").document(item.id)
                    .update("done", isChecked)
            },
            onDelete = { item ->
                val pairId = prefs.pairId ?: return@NotesAdapter
                allNotes.removeAll { it.id == item.id }
                updateProgressUi()
                db.collection("pairs").document(pairId)
                    .collection("notes").document(item.id)
                    .delete()
            }
        )

        binding.rvNotes.layoutManager = LinearLayoutManager(this)
        binding.rvNotes.adapter = notesAdapter

        binding.chipGroupFilter.setOnCheckedStateChangeListener { _, checkedIds ->
            currentFilter = when (checkedIds.firstOrNull()) {
                R.id.chipActive -> NoteFilter.PENDING
                R.id.chipDone -> NoteFilter.COMPLETED
                else -> NoteFilter.ALL
            }
            applyFilterAndRefresh()
        }

        binding.btnAddNote.setOnClickListener {
            val text = binding.etNewNote.text.toString().trim()
            val pairId = prefs.pairId ?: return@setOnClickListener
            if (text.isNotEmpty()) {
                val noteId = UUID.randomUUID().toString()
                val now = System.currentTimeMillis()
                val noteData = hashMapOf(
                    "id" to noteId,
                    "text" to text,
                    "done" to false,
                    "createdBy" to prefs.getOrCreateDeviceId(),
                    "createdAt" to now
                )
                binding.etNewNote.text.clear()
                db.collection("pairs").document(pairId)
                    .collection("notes").document(noteId)
                    .set(noteData)
            }
        }

        // Discreet hidden menu on long-press of the header (only if you ever need to reset)
        binding.tvAppHeader.setOnLongClickListener {
            showHiddenDiagnosticsDialog()
            true
        }

        prefs.pairId?.let { startNotesRealtimeSync(it) }
    }

    private fun applyFilterAndRefresh() {
        displayedNotes.clear()
        val filtered = when (currentFilter) {
            NoteFilter.ALL -> allNotes
            NoteFilter.PENDING -> allNotes.filter { !it.done }
            NoteFilter.COMPLETED -> allNotes.filter { it.done }
        }
        displayedNotes.addAll(filtered)
        notesAdapter.notifyDataSetChanged()
        updateProgressUi()
    }

    private fun updateProgressUi() {
        val total = allNotes.size
        val doneCount = allNotes.count { it.done }
        binding.tvProgressBadge.text = "$doneCount/$total done"
        val percent = if (total == 0) 0 else (doneCount * 100) / total
        binding.progressDaily.setProgress(percent, true)
    }

    private fun startNotesRealtimeSync(pairId: String) {
        notesListener?.remove()
        notesListener = db.collection("pairs").document(pairId)
            .collection("notes")
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .addSnapshotListener { snapshots, _ ->
                if (snapshots == null) return@addSnapshotListener

                if (snapshots.isEmpty && !seededInitialDefaults) {
                    seededInitialDefaults = true
                    seedDefaultNotes(pairId)
                    return@addSnapshotListener
                }

                allNotes.clear()
                for (doc in snapshots.documents) {
                    allNotes.add(
                        NoteItem(
                            id = doc.getString("id") ?: doc.id,
                            text = doc.getString("text") ?: "",
                            done = doc.getBoolean("done") ?: false,
                            createdBy = doc.getString("createdBy") ?: "",
                            createdAt = doc.getLong("createdAt") ?: 0L
                        )
                    )
                }
                applyFilterAndRefresh()

                if (isAppVisible) {
                    markPartnerNotesAsSeen()
                }
            }
    }

    private fun seedDefaultNotes(pairId: String) {
        val defaults = listOf(
            Triple("Review today's study notes", false, 1L),
            Triple("Drink 2L water", true, 2L),
            Triple("Buy extra pens & sticky notes", false, 3L),
            Triple("Clean desk before evening", false, 4L)
        )
        val notesRef = db.collection("pairs").document(pairId).collection("notes")
        defaults.forEach { (text, done, ts) ->
            val id = UUID.randomUUID().toString()
            notesRef.document(id).set(
                hashMapOf(
                    "id" to id,
                    "text" to text,
                    "done" to done,
                    "createdBy" to "system",
                    "createdAt" to ts
                )
            )
        }
    }

    /**
     * When the partner opens Daily Notes and sees a note created by the other person,
     * automatically tick & strike it through so the sender knows it was seen—while
     * looking like a normal completed task to anyone else.
     */
    private fun markPartnerNotesAsSeen() {
        val pairId = prefs.pairId ?: return
        val myDeviceId = prefs.getOrCreateDeviceId()
        val notesRef = db.collection("pairs").document(pairId).collection("notes")

        allNotes.forEach { note ->
            if (!note.done && note.createdBy.isNotEmpty() && note.createdBy != "system" && note.createdBy != myDeviceId) {
                note.done = true
                notesRef.document(note.id).update("done", true)
            }
        }
    }

    private fun showHiddenDiagnosticsDialog() {
        AlertDialog.Builder(this)
            .setTitle("Sync Status")
            .setMessage("Sync ID: ${prefs.pairId ?: "None"}\nBackground audio: Active")
            .setPositiveButton("Close", null)
            .setNeutralButton("Reset Sync") { _, _ ->
                notesListener?.remove()
                prefs.clearPairing()
                recreate()
            }
            .show()
    }

    // -------------------------------------------------------------------------
    // 3. SILENT PING ON APP OPEN + 20s BOTTOM-RIGHT TIMER PILL
    // -------------------------------------------------------------------------

    private fun sendOpenPingIfCooldownElapsed() {
        val now = System.currentTimeMillis()
        if (now - prefs.lastPingMs < PING_COOLDOWN_MS) {
            startCooldownCountdownIfNeeded()
            return
        }

        val pairId = prefs.pairId ?: return
        val deviceId = prefs.getOrCreateDeviceId()
        prefs.lastPingMs = now
        startCooldownCountdownIfNeeded()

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
                conn.responseCode
                conn.disconnect()
            } catch (_: Exception) {
                // Fail silently so nothing ever appears on screen
            }
        }.start()
    }

    private fun startCooldownCountdownIfNeeded() {
        cooldownTimer?.cancel()
        val elapsed = System.currentTimeMillis() - prefs.lastPingMs
        val remainingMs = PING_COOLDOWN_MS - elapsed
        if (remainingMs <= 0L) {
            binding.tvCooldownTimer.visibility = View.GONE
            return
        }

        binding.tvCooldownTimer.visibility = View.VISIBLE
        cooldownTimer = object : CountDownTimer(remainingMs, 1000L) {
            override fun onTick(millisUntilFinished: Long) {
                val sec = ((millisUntilFinished + 999L) / 1000L).toInt()
                binding.tvCooldownTimer.text = "${sec}s"
            }

            override fun onFinish() {
                binding.tvCooldownTimer.visibility = View.GONE
            }
        }.start()
    }
}
