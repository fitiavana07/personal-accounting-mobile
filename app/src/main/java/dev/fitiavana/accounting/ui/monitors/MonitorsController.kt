package dev.fitiavana.accounting.ui.monitors

import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.ViewModelProvider
import dev.fitiavana.accounting.AppContainer
import dev.fitiavana.accounting.R
import dev.fitiavana.accounting.features.monitors.Monitor
import dev.fitiavana.accounting.ui.alerts.NotificationPermission

/** Adding, editing and deleting monitors from an [activity]. */
class MonitorsController(private val activity: AppCompatActivity) {

    val viewModel: MonitorsViewModel

    private val notificationPermission = NotificationPermission(activity)

    init {
        val container = AppContainer.getInstance(activity)
        viewModel = ViewModelProvider(
            activity,
            MonitorsViewModelFactory(
                container.monitorRepository,
                container.erc20BalanceFetcher,
                container.monitorCheckManager
            )
        ).get(MonitorsViewModel::class.java)
    }

    /** Asks for the notification permission, then opens the new-monitor dialog. */
    fun add() {
        notificationPermission.request()
        showEditor(null)
    }

    fun edit(monitor: Monitor) = showEditor(monitor)

    fun confirmDelete(monitor: Monitor) {
        AlertDialog.Builder(activity)
            .setTitle(R.string.dialog_delete_monitor_title)
            .setMessage(activity.getString(R.string.dialog_delete_monitor_message, monitor.label))
            .setPositiveButton(R.string.action_delete) { _, _ -> viewModel.delete(monitor.id) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showEditor(existing: Monitor?) {
        EditMonitorDialog.show(activity, existing) { form, onDone -> viewModel.save(existing, form, onDone) }
    }
}
