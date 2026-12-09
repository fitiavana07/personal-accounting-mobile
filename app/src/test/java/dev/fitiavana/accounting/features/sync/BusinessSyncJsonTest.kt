package dev.fitiavana.accounting.features.sync

import dev.fitiavana.accounting.features.FormatException
import dev.fitiavana.accounting.features.accounts.Account
import dev.fitiavana.accounting.features.accounts.AccountTypes
import dev.fitiavana.accounting.features.accounts.LiquidityLevels
import dev.fitiavana.accounting.features.instruments.Instrument
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [21])
class BusinessSyncJsonTest {
    private val stamp = Stamp(1767225600123, "3f9a")

    private fun request(
        instruments: List<Versioned<Instrument>> = emptyList(),
        accounts: List<Versioned<Account>> = emptyList(),
    ) = BusinessSyncJson.request("3f9a", 41, instruments, accounts)

    private fun parse(
        instruments: String = "[]",
        accounts: String = "[]",
        rejected: String = "[]",
        cursor: Long = 57,
        hasMore: Boolean = false,
    ) = BusinessSyncJson.response(
        JSONObject(
            """{"cursor":$cursor,"hasMore":$hasMore,"instruments":$instruments,"accounts":$accounts,"rejected":$rejected}"""
        )
    )

    @Test
    fun requestCarriesDeviceIdAndCursor() {
        val json = request()
        assertEquals("3f9a", json.getString("deviceId"))
        assertEquals(41L, json.getLong("since"))
    }

    @Test
    fun liveInstrumentIsSentWithStampAndNoLocalOnlyFields() {
        val instrument = Instrument("BTC", "Bitcoin", "cryptocurrency", 8, coingeckoId = "bitcoin", stockApiSymbol = "X")
        val sent = request(instruments = listOf(Versioned("BTC", stamp, instrument))).getJSONArray("instruments").getJSONObject(0)
        assertEquals("BTC", sent.getString("code"))
        assertEquals("Bitcoin", sent.getString("note"))
        assertEquals("cryptocurrency", sent.getString("type"))
        assertEquals(8, sent.getInt("decimalPlaces"))
        assertEquals(1767225600123, sent.getJSONObject("stamp").getLong("time"))
        assertEquals("3f9a", sent.getJSONObject("stamp").getString("device"))
        assertFalse(sent.has("deleted"))
        assertFalse(sent.has("coingeckoId"))
        assertFalse(sent.has("stockApiSymbol"))
    }

    @Test
    fun instrumentTombstoneCarriesOnlyKeyStampAndDeleted() {
        val sent = request(instruments = listOf(Versioned("GLD", stamp, null))).getJSONArray("instruments").getJSONObject(0)
        assertEquals(setOf("stamp", "deleted", "code"), sent.keys().asSequence().toSet())
        assertTrue(sent.getBoolean("deleted"))
        assertEquals("GLD", sent.getString("code"))
    }

    @Test
    fun accountTombstoneCarriesOnlyKeyStampAndDeleted() {
        val sent = request(accounts = listOf(Versioned("a1", stamp, null))).getJSONArray("accounts").getJSONObject(0)
        assertEquals(setOf("stamp", "deleted", "id"), sent.keys().asSequence().toSet())
        assertEquals("a1", sent.getString("id"))
    }

    @Test
    fun accountLeavesOutAbsentOptionalFieldsAndNeverUsesJsonNull() {
        val account = Account("a1", "Cash", AccountTypes.EXPENSE)
        val sent = request(accounts = listOf(Versioned("a1", stamp, account))).getJSONArray("accounts").getJSONObject(0)
        assertEquals(setOf("stamp", "id", "name", "type"), sent.keys().asSequence().toSet())
    }

    @Test
    fun accountSendsEveryField() {
        val account = Account("a1", "Savings", AccountTypes.ASSET, "BTC", "USD", LiquidityLevels.CRYPTO, 4.5, true, "r1")
        val sent = request(accounts = listOf(Versioned("a1", stamp, account))).getJSONArray("accounts").getJSONObject(0)
        assertEquals("BTC", sent.getString("instrumentCode"))
        assertEquals("USD", sent.getString("intermediaryInstrumentCode"))
        assertEquals("crypto", sent.getString("liquidityLevel"))
        assertEquals(4.5, sent.getDouble("aprPercent"), 0.0)
        assertTrue(sent.getBoolean("incomeOnIntermediary"))
        assertEquals("r1", sent.getString("linkedRevenueAccountId"))
    }

    @Test
    fun everyAccountTypeAndLiquidityLevelRoundTrips() {
        AccountTypes.VALUES.forEach { type ->
            val account = Account("a", "N", type)
            val sent = request(accounts = listOf(Versioned("a", stamp, account))).getJSONArray("accounts")
            assertEquals(account, parse(accounts = sent.toString()).accounts.single().row)
        }
        LiquidityLevels.VALUES.forEach { level ->
            val account = Account("a", "N", AccountTypes.ASSET, liquidityLevel = level)
            val sent = request(accounts = listOf(Versioned("a", stamp, account))).getJSONArray("accounts")
            assertEquals(account, parse(accounts = sent.toString()).accounts.single().row)
        }
    }

    @Test
    fun everyInstrumentTypeRoundTrips() {
        listOf("currency", "cryptocurrency", "stock").forEach { type ->
            val instrument = Instrument("X", "Note", type, 2)
            val sent = request(instruments = listOf(Versioned("X", stamp, instrument))).getJSONArray("instruments")
            val back = parse(instruments = sent.toString()).instruments.single()
            assertEquals(instrument, back.row)
            assertEquals(stamp, back.stamp)
        }
    }

    @Test
    fun responseHoldsCursorAndHasMore() {
        val response = parse(cursor = 57, hasMore = true)
        assertEquals(57L, response.cursor)
        assertTrue(response.hasMore)
    }

    @Test
    fun responseRecordsMayBeAbsent() {
        val response = BusinessSyncJson.response(JSONObject("""{"cursor":3,"hasMore":false}"""))
        assertTrue(response.instruments.isEmpty())
        assertTrue(response.accounts.isEmpty())
        assertTrue(response.rejected.isEmpty())
    }

    @Test
    fun responseInstrumentWithoutNoteReadsAsEmptyNote() {
        val json = """[{"stamp":{"time":5,"device":"server"},"code":"EUR","type":"currency","decimalPlaces":2}]"""
        assertEquals("", parse(instruments = json).instruments.single().row?.note)
    }

    @Test
    fun responseTombstonesHaveNoRow() {
        val inst = """[{"stamp":{"time":5,"device":"server"},"deleted":true,"code":"EUR"}]"""
        val acc = """[{"stamp":{"time":6,"device":"server"},"deleted":true,"id":"5a1d"}]"""
        val response = parse(instruments = inst, accounts = acc)
        assertEquals(Versioned<Instrument>("EUR", Stamp(5, "server"), null), response.instruments.single())
        assertEquals(Versioned<Account>("5a1d", Stamp(6, "server"), null), response.accounts.single())
    }

    @Test
    fun responseAcceptsAnIntegerApr() {
        val json = """[{"stamp":{"time":5,"device":"server"},"id":"a","name":"N","type":"asset","aprPercent":4}]"""
        assertEquals(4.0, parse(accounts = json).accounts.single().row?.aprPercent!!, 0.0)
    }

    @Test
    fun responseRejections() {
        val json = """[{"kind":"account","id":"7b0c","reason":"DUPLICATE_NAME","message":"Already there"}]"""
        assertEquals(Rejection("account", "7b0c", "DUPLICATE_NAME", "Already there"), parse(rejected = json).rejected.single())
    }

    @Test
    fun responseWithoutStampIsRefused() {
        val json = """[{"code":"EUR","note":"","type":"currency","decimalPlaces":2}]"""
        assertThrows(FormatException::class.java) { parse(instruments = json) }
    }

    @Test
    fun responseWithoutCursorIsRefused() {
        assertThrows(FormatException::class.java) { BusinessSyncJson.response(JSONObject("""{"hasMore":false}""")) }
    }
}
