package dev.fitiavana.accounting.features.monitors

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.PrimaryKey
import dev.fitiavana.accounting.network.p2p.P2pSide
import java.math.BigDecimal

/**
 * A monitor of one of two [type]s, checked about every [intervalMinutes].
 *
 * - [TYPE_DEFI]: notifies when [holderAddress]'s balance of the ERC-20 [tokenAddress] on Base is greater than
 *   [threshold] (a decimal in token units, kept as text so it is exact; 0 is valid). [tokenSymbol] and
 *   [tokenDecimals] are read from the token when the monitor is saved.
 * - [TYPE_BINANCE_P2P]: notifies on the top USDT price in [P2P_UNIT] on Binance P2P for [side]: a Buy USDT
 *   monitor when the price is less than [threshold], a Sell USDT monitor when it is greater (an integer).
 *   The address and token columns are unused (empty) and [tokenSymbol] holds the unit.
 */
@Entity(tableName = "monitors")
data class Monitor(
    @PrimaryKey val id: String,
    val label: String,
    val holderAddress: String,
    val tokenAddress: String,
    val tokenSymbol: String,
    val tokenDecimals: Int,
    val threshold: String,
    val intervalMinutes: Int,
    val createdAt: Long,
    @ColumnInfo(defaultValue = "'$TYPE_DEFI'") val type: String = TYPE_DEFI,
    /** A [P2pSide] name for a P2P monitor, null for a DeFi one. */
    val side: String? = null
) {
    val thresholdValue: BigDecimal get() = BigDecimal(threshold)

    val isP2p: Boolean get() = type == TYPE_BINANCE_P2P

    val p2pSide: P2pSide? get() = if (isP2p) side?.let { P2pSide.valueOf(it) } else null

    /** Whether [value] (a balance, or a P2P price) is on the notifying side of the threshold. */
    fun isMet(value: BigDecimal): Boolean =
        if (p2pSide == P2pSide.BUY) value < thresholdValue else value > thresholdValue

    /**
     * Changes whenever the monitor is edited in a way that restarts its crossing detection. A DeFi
     * monitor keeps the signature it had before there were types, so saved states stay valid.
     */
    val signature: String
        get() = if (isP2p) "$type|$side|$threshold" else "$holderAddress|$tokenAddress|$threshold"

    companion object {
        const val TYPE_DEFI = "DEFI"
        const val TYPE_BINANCE_P2P = "BINANCE_P2P"
        const val P2P_UNIT = "Ar"
        val INTERVALS_MINUTES = listOf(15, 30)
    }
}

/**
 * Device-local detection state of a monitor; never synced or backed up. [signature] is the monitor's
 * [Monitor.signature] when the state was written, so a stale state is discarded and re-seeded.
 * [lastBalance] is the last balance read, in token units, for display when a fetch fails.
 */
@Entity(
    tableName = "monitor_states",
    foreignKeys = [
        ForeignKey(
            entity = Monitor::class,
            parentColumns = ["id"],
            childColumns = ["monitorId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class MonitorState(
    @PrimaryKey val monitorId: String,
    val armed: Boolean,
    val signature: String,
    val lastCheckedAt: Long,
    val lastBalance: String?
)
