package dev.fitiavana.accounting.ui.sync

import android.content.Context
import dev.fitiavana.accounting.R
import dev.fitiavana.accounting.features.sync.BusinessSyncResult
import dev.fitiavana.accounting.features.sync.BusinessSyncStatus
import dev.fitiavana.accounting.features.sync.Rejection
import java.text.DateFormat
import java.util.Date

/** Words for the result of the last business-app synchronisation. */
object BusinessSyncResultFormatter {
    fun status(context: Context, result: BusinessSyncResult?): String {
        if (result == null) return context.getString(R.string.biz_sync_never)
        val message = result.message.orEmpty()
        return when (result.status) {
            BusinessSyncStatus.SYNCED ->
                context.getString(R.string.biz_sync_status_synced, DateFormat.getDateTimeInstance().format(Date(result.at)))
            BusinessSyncStatus.NOT_CONFIGURED -> context.getString(R.string.biz_sync_status_not_configured)
            BusinessSyncStatus.TOKEN_REJECTED -> context.getString(R.string.biz_sync_status_token_rejected)
            BusinessSyncStatus.BAD_REQUEST -> context.getString(R.string.biz_sync_status_bad_request, message).trim()
            BusinessSyncStatus.UNAVAILABLE -> context.getString(R.string.biz_sync_status_unavailable, message).trim()
            BusinessSyncStatus.APPLY_FAILED -> context.getString(R.string.biz_sync_status_apply_failed, message).trim()
        }
    }

    /** One line per record the server did not take, with what the user can do about it; empty when there is none. */
    fun rejected(context: Context, rejected: List<Rejection>): String {
        if (rejected.isEmpty()) return ""
        return context.getString(R.string.biz_sync_rejected_title) + rejected.joinToString("") { "\n• " + line(context, it) }
    }

    private fun line(context: Context, rejection: Rejection): String {
        val id = when (rejection.reason) {
            "DUPLICATE_NAME" -> R.string.biz_sync_rejected_duplicate_name
            "IN_USE" -> R.string.biz_sync_rejected_in_use
            "UNKNOWN_INSTRUMENT" -> R.string.biz_sync_rejected_unknown_instrument
            "INVALID" -> R.string.biz_sync_rejected_invalid
            else -> R.string.biz_sync_rejected_other
        }
        return context.getString(id, rejection.message)
    }
}
