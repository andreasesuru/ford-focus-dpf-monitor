package com.example.fordfocusdpfscan.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.fordfocusdpfscan.R
import com.example.fordfocusdpfscan.data.db.MaintenanceReminder
import com.example.fordfocusdpfscan.ui.v6.ScaleBarView
import com.example.fordfocusdpfscan.ui.v6.V6

// ═══════════════════════════════════════════════════════════════════════════════
// MaintenanceAdapter.kt — v6 maintenance reminder cards.
//
// Each card: coloured left edge + status (In regola / In scadenza / Urgente /
// Scaduto), "Scade tra N km" in large type, a km scale with the current
// position, done / next km and the actions. The ECU-managed oil service only
// lets the user change its interval ("Intervallo"): no Fatto / Elimina.
// ═══════════════════════════════════════════════════════════════════════════════

class MaintenanceAdapter(
    private val onDoneClick: (MaintenanceReminder) -> Unit,
    private val onEditClick: (MaintenanceReminder) -> Unit,
    private val onDeleteClick: (MaintenanceReminder) -> Unit
) : ListAdapter<MaintenanceAdapter.Item, MaintenanceAdapter.ViewHolder>(ItemDiffCallback()) {

    /** A reminder with the current odometer, so km left can be computed without a live source. */
    data class Item(val reminder: MaintenanceReminder, val currentOdometer: Long)

    private class ItemDiffCallback : DiffUtil.ItemCallback<Item>() {
        override fun areItemsTheSame(old: Item, new: Item) = old.reminder.id == new.reminder.id
        override fun areContentsTheSame(old: Item, new: Item) = old == new
    }

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val statusBar: View = view.findViewById(R.id.viewStatusBar)
        val tvTitle: TextView = view.findViewById(R.id.tvTitle)
        val tvBadge: TextView = view.findViewById(R.id.tvStatusBadge)
        val autoRow: View = view.findViewById(R.id.autoRow)
        val tvRemaining: TextView = view.findViewById(R.id.tvKmRemaining)
        val scale: ScaleBarView = view.findViewById(R.id.scaleBar)
        val tvDoneAt: TextView = view.findViewById(R.id.tvDoneAt)
        val tvNextAt: TextView = view.findViewById(R.id.tvNextAt)
        val btnDone: TextView = view.findViewById(R.id.btnDone)
        val btnEdit: TextView = view.findViewById(R.id.btnEdit)
        val btnDelete: TextView = view.findViewById(R.id.btnDelete)

        init {
            // Clip the status edge to the card's rounded corners.
            view.clipToOutline = true
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder =
        ViewHolder(LayoutInflater.from(parent.context).inflate(R.layout.item_maintenance_card, parent, false))

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = getItem(position)
        val r = item.reminder
        val odo = item.currentOdometer
        val known = odo > 0L

        val status = r.status(odo)
        val (color, label) = when (status) {
            MaintenanceReminder.Status.OK -> V6.OK to "In regola"
            MaintenanceReminder.Status.WARNING -> V6.WARN to "In scadenza"
            MaintenanceReminder.Status.DANGER -> V6.BAD to "Urgente"
            MaintenanceReminder.Status.OVERDUE -> V6.BAD to "Scaduto"
        }
        val shown = if (known) color else V6.TX2

        holder.statusBar.setBackgroundColor(if (known) color else V6.LINE2)
        holder.tvTitle.text = r.title
        holder.tvBadge.text = if (known) label else "km non letti"
        holder.tvBadge.setTextColor(if (known) color else V6.TX3)
        holder.autoRow.visibility = if (r.isAutoManaged) View.VISIBLE else View.GONE

        val kmLeft = r.kmRemaining(odo)
        holder.tvRemaining.text = when {
            !known -> "A ${V6.num(r.dueAtKm())} km"
            status == MaintenanceReminder.Status.OVERDUE -> "Scaduto da ${V6.num(-kmLeft)} km"
            else -> "Scade tra ${V6.num(kmLeft)} km"
        }
        holder.tvRemaining.setTextColor(shown)
        holder.scale.set(if (known) r.progressPercent(odo) / 100f else 0f, shown)

        holder.tvDoneAt.text = if (r.lastDoneKm > 0) "Fatto · ${V6.num(r.lastDoneKm)} km" else "Fatto · --"
        holder.tvNextAt.text = "Prossimo · ${V6.num(r.dueAtKm())} km"

        if (r.isAutoManaged) {
            // The "done" km comes from the ECU; only the interval (alert limit) is editable.
            holder.btnDone.visibility = View.GONE
            holder.btnDelete.visibility = View.INVISIBLE
            holder.btnEdit.text = "Intervallo"
            holder.btnEdit.setOnClickListener { onEditClick(r) }
        } else {
            holder.btnDone.visibility = View.VISIBLE
            holder.btnDelete.visibility = View.VISIBLE
            holder.btnEdit.text = "Modifica"
            holder.btnDone.setOnClickListener { onDoneClick(r) }
            holder.btnEdit.setOnClickListener { onEditClick(r) }
            holder.btnDelete.setOnClickListener { onDeleteClick(r) }
        }
    }
}
