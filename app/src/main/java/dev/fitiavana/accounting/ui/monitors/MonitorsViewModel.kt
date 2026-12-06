package dev.fitiavana.accounting.ui.monitors

import android.os.Handler
import android.os.Looper
import androidx.lifecycle.LiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import dev.fitiavana.accounting.features.monitors.Monitor
import dev.fitiavana.accounting.features.monitors.MonitorCheckManager
import dev.fitiavana.accounting.features.monitors.MonitorRepository
import dev.fitiavana.accounting.network.evm.Erc20BalanceFetcher
import dev.fitiavana.accounting.network.evm.Erc20Codec
import dev.fitiavana.accounting.network.evm.RpcException
import dev.fitiavana.accounting.network.evm.TokenInfo
import dev.fitiavana.accounting.network.p2p.P2pSide
import java.math.BigDecimal

/** What the user typed in the monitor dialog. */
data class MonitorForm(
    val label: String,
    val holder: String,
    val token: String,
    val threshold: String,
    val intervalMinutes: Int,
    /** [Monitor.TYPE_DEFI] or [Monitor.TYPE_BINANCE_P2P]; a P2P form ignores [holder] and [token]. */
    val type: String = Monitor.TYPE_DEFI,
    val side: P2pSide = P2pSide.BUY
) {
    val isP2p: Boolean get() = type == Monitor.TYPE_BINANCE_P2P
}

enum class MonitorSaveError { LABEL, HOLDER, TOKEN, THRESHOLD, NOT_A_TOKEN, NO_NETWORK, FAILED }

/** The configured monitors, and creating, editing and deleting them. */
class MonitorsViewModel(
    private val repository: MonitorRepository,
    private val fetcher: Erc20BalanceFetcher,
    private val manager: MonitorCheckManager
) : ViewModel() {

    val items: LiveData<List<Monitor>> = repository.getAll()

    /** What is wrong with the typed values themselves (no network involved), or null. */
    fun validate(form: MonitorForm): MonitorSaveError? = when {
        form.label.isBlank() -> MonitorSaveError.LABEL
        form.isP2p -> if (parseIntegerThreshold(form.threshold) == null) MonitorSaveError.THRESHOLD else null
        !Erc20Codec.isValidAddress(form.holder.trim()) -> MonitorSaveError.HOLDER
        !Erc20Codec.isValidAddress(form.token.trim()) -> MonitorSaveError.TOKEN
        parseThreshold(form.threshold) == null -> MonitorSaveError.THRESHOLD
        else -> null
    }

    /**
     * Saves in the background (a new monitor when [existing] is null, otherwise [existing] edited): the token's
     * symbol and decimals are read from the chain first. [onDone] runs on the main thread with what went wrong,
     * or null once saved.
     */
    fun save(existing: Monitor?, form: MonitorForm, onDone: (MonitorSaveError?) -> Unit) {
        validate(form)?.let { return onDone(it) }
        Thread {
            val result = saveSync(existing, form)
            Handler(Looper.getMainLooper()).post { onDone(result) }
        }.start()
    }

    internal fun saveSync(existing: Monitor?, form: MonitorForm): MonitorSaveError? {
        validate(form)?.let { return it }
        val label = form.label.trim()
        if (form.isP2p) {
            saveP2p(existing, label, form)
        } else {
            saveDefi(existing, label, form)?.let { return it }
        }
        manager.refreshSchedule()
        try {
            // Reads the value now, so one that already meets the condition notifies without waiting for the alarm.
            manager.check()
        } catch (e: Exception) {
            // The monitor is saved; the next alarm checks it.
        }
        return null
    }

    private fun saveP2p(existing: Monitor?, label: String, form: MonitorForm) {
        val threshold = parseIntegerThreshold(form.threshold)!!
        if (existing == null) {
            repository.createP2p(label, form.side, threshold, form.intervalMinutes)
        } else {
            repository.update(
                existing.copy(
                    label = label, holderAddress = "", tokenAddress = "", tokenSymbol = Monitor.P2P_UNIT,
                    tokenDecimals = 0, threshold = threshold, intervalMinutes = form.intervalMinutes,
                    type = Monitor.TYPE_BINANCE_P2P, side = form.side.name
                )
            )
        }
    }

    /** Null once saved, otherwise what went wrong (reading the token failed). */
    private fun saveDefi(existing: Monitor?, label: String, form: MonitorForm): MonitorSaveError? {
        val holder = form.holder.trim()
        val threshold = parseThreshold(form.threshold)!!
        val token = existing?.tokenAddress?.takeIf { it.equals(form.token.trim(), ignoreCase = true) } ?: form.token.trim()
        val info = if (existing != null && !existing.isP2p && existing.tokenAddress == token) {
            TokenInfo(existing.tokenSymbol, existing.tokenDecimals)
        } else {
            try {
                fetcher.fetchTokenInfo(token)
            } catch (e: RpcException.NoNetwork) {
                return MonitorSaveError.NO_NETWORK
            } catch (e: RpcException.Malformed) {
                return MonitorSaveError.NOT_A_TOKEN
            } catch (e: RpcException.Rpc) {
                return MonitorSaveError.NOT_A_TOKEN
            } catch (e: Exception) {
                return MonitorSaveError.FAILED
            }
        }
        if (existing == null) {
            repository.create(label, holder, token, info.symbol, info.decimals, threshold, form.intervalMinutes)
        } else {
            repository.update(
                existing.copy(
                    label = label, holderAddress = holder, tokenAddress = token, tokenSymbol = info.symbol,
                    tokenDecimals = info.decimals, threshold = threshold, intervalMinutes = form.intervalMinutes,
                    type = Monitor.TYPE_DEFI, side = null
                )
            )
        }
        return null
    }

    fun delete(id: String) {
        Thread { deleteSync(id) }.start()
    }

    internal fun deleteSync(id: String) {
        repository.delete(id)
        manager.refreshSchedule()
    }

    /**
     * App start: re-arms the alarm, which a force stop clears. [onHasMonitors] runs on the main thread when
     * monitors exist, so the caller can make sure notifications are allowed.
     */
    fun ensureScheduled(onHasMonitors: () -> Unit = {}) {
        Thread {
            if (ensureScheduledSync()) Handler(Looper.getMainLooper()).post(onHasMonitors)
        }.start()
    }

    /** Re-arms the alarm; returns whether any monitor exists. */
    internal fun ensureScheduledSync(): Boolean {
        manager.refreshSchedule()
        return repository.getAllSync().isNotEmpty()
    }

    companion object {
        /** A number of zero or more such as "0", "2,5" or "1000.25", as plain text without trailing zeros; null otherwise. */
        fun parseThreshold(text: String): String? {
            val value = text.trim().replace(',', '.').toBigDecimalOrNull() ?: return null
            return value.takeIf { it.signum() >= 0 }?.stripTrailingZeros()?.toPlainString()
        }

        /** A whole number of zero or more such as "4500", as plain text; null otherwise (no decimals). */
        fun parseIntegerThreshold(text: String): String? =
            text.trim().takeIf { it.isNotEmpty() && it.all(Char::isDigit) }?.toBigInteger()?.toString()
    }
}

class MonitorsViewModelFactory(
    private val repository: MonitorRepository,
    private val fetcher: Erc20BalanceFetcher,
    private val manager: MonitorCheckManager
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        @Suppress("UNCHECKED_CAST")
        return MonitorsViewModel(repository, fetcher, manager) as T
    }
}
