package com.dailynotes.reminder

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class NoteItem(
    val id: String,
    val text: String,
    var done: Boolean,
    val createdBy: String = "",
    val createdAt: Long = 0L
)

class PrefsManager(context: Context) {

    private val prefs = context.getSharedPreferences("daily_notes_prefs", Context.MODE_PRIVATE)

    var isPaired: Boolean
        get() = prefs.getBoolean("is_paired", false)
        set(value) = prefs.edit().putBoolean("is_paired", value).apply()

    var pairId: String?
        get() = prefs.getString("pair_id", null)
        set(value) = prefs.edit().putString("pair_id", value).apply()

    var lastPingMs: Long
        get() = prefs.getLong("last_ping_ms", 0L)
        set(value) = prefs.edit().putLong("last_ping_ms", value).apply()

    fun getOrCreateDeviceId(): String {
        val existing = prefs.getString("device_id", null)
        if (existing != null) return existing
        val created = UUID.randomUUID().toString()
        prefs.edit().putString("device_id", created).apply()
        return created
    }

    fun loadNotes(): MutableList<NoteItem> {
        val raw = prefs.getString("notes_json", null)
        if (raw == null) {
            val defaults = defaultNotes()
            saveNotes(defaults)
            return defaults
        }
        val list = mutableListOf<NoteItem>()
        val array = JSONArray(raw)
        for (i in 0 until array.length()) {
            val obj = array.getJSONObject(i)
            list.add(
                NoteItem(
                    id = obj.getString("id"),
                    text = obj.getString("text"),
                    done = obj.getBoolean("done")
                )
            )
        }
        return list
    }

    fun saveNotes(notes: List<NoteItem>) {
        val array = JSONArray()
        notes.forEach { note ->
            val obj = JSONObject()
            obj.put("id", note.id)
            obj.put("text", note.text)
            obj.put("done", note.done)
            array.put(obj)
        }
        prefs.edit().putString("notes_json", array.toString()).apply()
    }

    fun clearPairing() {
        prefs.edit()
            .remove("is_paired")
            .remove("pair_id")
            .remove("last_ping_ms")
            .apply()
    }

    private fun defaultNotes(): MutableList<NoteItem> = mutableListOf(
        NoteItem(UUID.randomUUID().toString(), "Review today's study notes", false),
        NoteItem(UUID.randomUUID().toString(), "Drink 2L water", true),
        NoteItem(UUID.randomUUID().toString(), "Buy extra pens & sticky notes", false),
        NoteItem(UUID.randomUUID().toString(), "Clean desk before evening", false)
    )
}
