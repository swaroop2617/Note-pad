package com.dailynotes.reminder

import android.graphics.Paint
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.dailynotes.reminder.databinding.ItemNoteBinding

class NotesAdapter(
    private val items: MutableList<NoteItem>,
    private val onToggle: (NoteItem, Boolean) -> Unit,
    private val onDelete: (NoteItem) -> Unit
) : RecyclerView.Adapter<NotesAdapter.NoteViewHolder>() {

    inner class NoteViewHolder(val binding: ItemNoteBinding) :
        RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): NoteViewHolder {
        val binding = ItemNoteBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return NoteViewHolder(binding)
    }

    override fun onBindViewHolder(holder: NoteViewHolder, position: Int) {
        val item = items[position]
        with(holder.binding) {
            cbDone.setOnCheckedChangeListener(null)
            cbDone.isChecked = item.done
            tvNoteText.text = item.text

            // Visual polish: subtle fade & strikethrough when completed
            cardNote.alpha = if (item.done) 0.65f else 1.0f
            tvNoteText.paintFlags = if (item.done) {
                tvNoteText.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
            } else {
                tvNoteText.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
            }

            // Tap anywhere on the card to toggle
            cardNote.setOnClickListener {
                cbDone.isChecked = !cbDone.isChecked
            }

            cbDone.setOnCheckedChangeListener { _, isChecked ->
                item.done = isChecked
                val pos = holder.bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) {
                    notifyItemChanged(pos)
                }
                onToggle(item, isChecked)
            }

            btnDeleteNote.setOnClickListener {
                val idx = holder.bindingAdapterPosition
                if (idx != RecyclerView.NO_POSITION) {
                    val removed = items.removeAt(idx)
                    notifyItemRemoved(idx)
                    onDelete(removed)
                }
            }
        }
    }

    override fun getItemCount(): Int = items.size
}
