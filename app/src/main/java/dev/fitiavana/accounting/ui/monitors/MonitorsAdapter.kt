package dev.fitiavana.accounting.ui.monitors

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import dev.fitiavana.accounting.R
import dev.fitiavana.accounting.features.monitors.Monitor
import dev.fitiavana.accounting.features.monitors.MonitorAmount
import dev.fitiavana.accounting.network.p2p.P2pSide

/** One card per monitor: its label, when it fires and, for a DeFi monitor, the holder address. Tap edits it, the bin deletes it. */
class MonitorsAdapter(
    private val onClick: (Monitor) -> Unit,
    private val onDelete: (Monitor) -> Unit
) : RecyclerView.Adapter<MonitorsAdapter.ViewHolder>() {

    private var items: List<Monitor> = emptyList()

    fun submit(list: List<Monitor>) {
        items = list
        notifyDataSetChanged()
    }

    override fun getItemCount() = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder = ViewHolder.inflate(parent)

    override fun onBindViewHolder(holder: ViewHolder, position: Int) = holder.bind(items[position], onClick, onDelete)

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val label: TextView = view.findViewById(R.id.text_monitor_label)
        private val condition: TextView = view.findViewById(R.id.text_monitor_condition)
        private val holderAddress: TextView = view.findViewById(R.id.text_monitor_holder)
        private val delete: View = view.findViewById(R.id.btn_delete_monitor)

        fun bind(monitor: Monitor, onClick: (Monitor) -> Unit, onDelete: (Monitor) -> Unit) {
            label.text = monitor.label
            condition.text = itemView.context.getString(
                when (monitor.p2pSide) {
                    P2pSide.BUY -> R.string.monitor_item_condition_buy
                    P2pSide.SELL -> R.string.monitor_item_condition_sell
                    null -> R.string.monitor_item_condition
                },
                MonitorAmount.format(monitor.thresholdValue), monitor.tokenSymbol, monitor.intervalMinutes
            )
            holderAddress.text = shorten(monitor.holderAddress)
            holderAddress.visibility = if (monitor.isP2p) View.GONE else View.VISIBLE
            itemView.setOnClickListener { onClick(monitor) }
            delete.setOnClickListener { onDelete(monitor) }
        }

        companion object {
            fun inflate(parent: ViewGroup) =
                ViewHolder(LayoutInflater.from(parent.context).inflate(R.layout.item_monitor, parent, false))

            /** `0xB99B…7Cf5`: enough to recognise an address. */
            fun shorten(address: String) = if (address.length > 12) address.take(6) + "…" + address.takeLast(4) else address
        }
    }
}
