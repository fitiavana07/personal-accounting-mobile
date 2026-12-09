package dev.fitiavana.accounting.features.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.fitiavana.accounting.features.accounts.Account
import dev.fitiavana.accounting.features.crypto.SecretCipher
import dev.fitiavana.accounting.features.instruments.Instrument
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [21])
class BusinessSyncRepositoryTest {
    private class FakeSecretCipher : SecretCipher {
        override fun seal(plain: String): String = plain.reversed()
        override fun open(sealed: String): String? = sealed.reversed()
    }

    private val token = "bza_" + "A1b2C3d4E5".repeat(4) + "xyz"
    private lateinit var device: SyncDevice
    private lateinit var settings: BusinessSyncSettingsStore
    private lateinit var repository: BusinessSyncRepository

    /** Every request the fake server received, and what it answers (one scripted answer per request). */
    private val requests = mutableListOf<JSONObject>()
    private val urls = mutableListOf<String>()
    private val tokens = mutableListOf<String>()
    private val answers = ArrayDeque<BusinessSyncReply>()

    private val api = object : BusinessSyncApi {
        override fun post(baseUrl: String, token: String, body: JSONObject): BusinessSyncReply {
            urls += baseUrl
            tokens += token
            requests += JSONObject(body.toString())
            return answers.removeFirstOrNull() ?: serverAnswer()
        }
    }

    @Before
    fun setUp() {
        device = SyncDevice("3f9a", now = 1_000)
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("business-repo-test", Context.MODE_PRIVATE).edit().clear().commit()
        settings = BusinessSyncSettingsStore(context.getSharedPreferences("business-repo-test", Context.MODE_PRIVATE), FakeSecretCipher())
        settings.setApiUrl("https://biz.example.com")
        settings.setToken(token)
        repository = BusinessSyncRepository(
            tracker = device.tracker,
            sync = device.sync,
            acknowledged = device.db.serverSyncMetaDao(),
            settings = settings,
            api = api,
            deviceId = { device.id },
            now = { 5_000 },
        )
    }

    @After
    fun tearDown() = device.close()

    // --- scripting the server -------------------------------------------------------------

    private fun serverAnswer(
        cursor: Long = 57,
        hasMore: Boolean = false,
        instruments: List<String> = emptyList(),
        accounts: List<String> = emptyList(),
        rejected: List<String> = emptyList(),
    ) = BusinessSyncReply.Body(
        JSONObject(
            """{"cursor":$cursor,"hasMore":$hasMore,"instruments":[${instruments.joinToString()}],""" +
                """"accounts":[${accounts.joinToString()}],"rejected":[${rejected.joinToString()}]}"""
        )
    )

    private fun answer(reply: BusinessSyncReply) = answers.addLast(reply)

    private fun remoteInstrument(code: String, time: Long, type: String = "currency", note: String = "") =
        """{"stamp":{"time":$time,"device":"server"},"code":"$code","note":"$note","type":"$type","decimalPlaces":2}"""

    private fun remoteInstrumentTombstone(code: String, time: Long) =
        """{"stamp":{"time":$time,"device":"server"},"deleted":true,"code":"$code"}"""

    private fun remoteAccount(id: String, time: Long, name: String = "Remote", type: String = "expense", extra: String = "") =
        """{"stamp":{"time":$time,"device":"server"},"id":"$id","name":"$name","type":"$type"$extra}"""

    private fun remoteAccountTombstone(id: String, time: Long) =
        """{"stamp":{"time":$time,"device":"server"},"deleted":true,"id":"$id"}"""

    private fun rejection(kind: String, id: String, reason: String) =
        """{"kind":"$kind","id":"$id","reason":"$reason","message":"$reason message"}"""

    private fun sent(request: Int, key: String): List<JSONObject> =
        requests[request].optJSONArray(key).let { array -> (0 until (array?.length() ?: 0)).map { array!!.getJSONObject(it) } }

    private fun sentIds(request: Int, key: String, idName: String) = sent(request, key).map { it.getString(idName) }.toSet()

    private fun syncOk(): BusinessSyncResult = repository.sync()!!.also { assertEquals(BusinessSyncStatus.SYNCED, it.status) }

    private fun localInstrument(code: String) = device.db.instrumentDao().getAllSync().firstOrNull { it.code == code }

    private fun localAccount(id: String) = device.db.accountDao().getAllSync().firstOrNull { it.id == id }

    private fun seedLocal() {
        device.instruments.insert(Instrument("USD", "US Dollar", "currency", 2))
        device.accounts.insert(Account("a1", "Savings", "asset", "USD"))
    }

    // --- what is sent -----------------------------------------------------------------------

    @Test
    fun `the first synchronisation sends everything, with the device id, a zero cursor and the token`() {
        seedLocal()

        syncOk()

        assertEquals(1, requests.size)
        assertEquals("3f9a", requests[0].getString("deviceId"))
        assertEquals(0L, requests[0].getLong("since"))
        assertEquals(setOf("USD"), sentIds(0, "instruments", "code"))
        assertEquals(setOf("a1"), sentIds(0, "accounts", "id"))
        assertEquals(listOf("https://biz.example.com"), urls)
        assertEquals(listOf(token), tokens)
    }

    @Test
    fun `records are sent with their stamp from sync_meta`() {
        seedLocal()
        val stamp = device.stampOf(SyncKind.ACCOUNT, "a1")

        syncOk()

        val account = sent(0, "accounts").single()
        assertEquals(stamp.time, account.getJSONObject("stamp").getLong("time"))
        assertEquals("3f9a", account.getJSONObject("stamp").getString("device"))
    }

    @Test
    fun `records the server acknowledged are not sent again`() {
        seedLocal()
        syncOk()

        syncOk()

        assertTrue(sent(1, "instruments").isEmpty())
        assertTrue(sent(1, "accounts").isEmpty())
    }

    @Test
    fun `a record edited since is sent again and the others are not`() {
        seedLocal()
        syncOk()
        device.now = 9_000
        device.accounts.update(Account("a1", "Savings 2", "asset", "USD"))

        syncOk()

        assertEquals(setOf("a1"), sentIds(1, "accounts", "id"))
        assertTrue(sent(1, "instruments").isEmpty())
    }

    @Test
    fun `a deleted record is sent as a tombstone`() {
        seedLocal()
        syncOk()
        device.now = 9_000
        device.accounts.delete(Account("a1", "Savings", "asset", "USD"))

        syncOk()

        val tombstone = sent(1, "accounts").single()
        assertEquals("a1", tombstone.getString("id"))
        assertTrue(tombstone.getBoolean("deleted"))
        assertFalse(tombstone.has("name"))
    }

    @Test
    fun `an unstamped record is stamped before it is sent`() {
        device.db.instrumentDao().insert(Instrument("OLD", "Old", "currency", 2)) // no repository: no stamp

        syncOk()

        val stamp = sent(0, "instruments").single().getJSONObject("stamp")
        assertTrue(stamp.getLong("time") > 0)
        assertEquals("3f9a", stamp.getString("device"))
    }

    @Test
    fun `a request is sent even when there is nothing to send`() {
        syncOk()

        assertEquals(1, requests.size)
        assertTrue(sent(0, "instruments").isEmpty())
    }

    // --- what is received -------------------------------------------------------------------

    @Test
    fun `a newer remote record is written locally with its stamp`() {
        answer(serverAnswer(instruments = listOf(remoteInstrument("EUR", 9_999, note = "Euro"))))

        syncOk()

        assertEquals(Instrument("EUR", "Euro", "currency", 2), localInstrument("EUR"))
        assertEquals(Stamp(9_999, "server"), device.stampOf(SyncKind.INSTRUMENT, "EUR"))
    }

    @Test
    fun `a remote record is applied over an older local one`() {
        seedLocal()
        answer(serverAnswer(accounts = listOf(remoteAccount("a1", 99_999, "Renamed", "asset", ""","instrumentCode":"USD""""))))

        syncOk()

        assertEquals("Renamed", localAccount("a1")?.name)
    }

    @Test
    fun `an older remote record is not written`() {
        seedLocal()
        answer(serverAnswer(accounts = listOf(remoteAccount("a1", 1, "Stale", "asset"))))

        syncOk()

        assertEquals("Savings", localAccount("a1")?.name)
    }

    @Test
    fun `a remote tombstone deletes the local record`() {
        seedLocal()
        answer(serverAnswer(accounts = listOf(remoteAccountTombstone("a1", 99_999))))

        syncOk()

        assertNull(localAccount("a1"))
        assertTrue(device.meta.getValue(RecordKey(SyncKind.ACCOUNT, "a1")).deleted)
    }

    @Test
    fun `instruments are applied before the accounts that use them`() {
        answer(
            serverAnswer(
                instruments = listOf(remoteInstrument("EUR", 9_000)),
                accounts = listOf(remoteAccount("n1", 9_001, "New", "asset", ""","instrumentCode":"EUR"""")),
            )
        )

        syncOk()

        assertEquals("EUR", localAccount("n1")?.instrumentCode)
    }

    @Test
    fun `an account that uses an instrument the server deleted loses the reference, as in P2P sync`() {
        seedLocal()
        answer(serverAnswer(instruments = listOf(remoteInstrumentTombstone("USD", 99_999))))

        syncOk()

        assertNull(localInstrument("USD"))
        assertNull(localAccount("a1")?.instrumentCode)
    }

    @Test
    fun `the clock moves past every stamp received`() {
        answer(serverAnswer(instruments = listOf(remoteInstrument("EUR", 50_000))))
        syncOk()

        device.instruments.insert(Instrument("GBP", "Pound", "currency", 2))

        assertTrue(device.stampOf(SyncKind.INSTRUMENT, "GBP").time > 50_000)
    }

    @Test
    fun `received records are acknowledged, so they are not sent back`() {
        answer(serverAnswer(instruments = listOf(remoteInstrument("EUR", 9_999))))
        syncOk()

        syncOk()

        assertTrue(sent(1, "instruments").isEmpty())
    }

    @Test
    fun `a received record that lost to a newer local edit is sent back`() {
        seedLocal()
        syncOk()
        device.now = 80_000
        device.accounts.update(Account("a1", "Local newer", "asset", "USD"))
        answer(serverAnswer(accounts = listOf(remoteAccount("a1", 2_000, "Server older", "asset", ""","instrumentCode":"USD""""))))
        syncOk()

        syncOk()

        assertEquals(setOf("a1"), sentIds(2, "accounts", "id"))
        assertEquals("Local newer", localAccount("a1")?.name)
    }

    @Test
    fun `applying server changes does not announce a local change`() {
        var announced = 0
        val job = CoroutineScope(Dispatchers.Unconfined).launch { device.tracker.changes.collect { announced++ } }
        answer(serverAnswer(instruments = listOf(remoteInstrument("EUR", 9_999))))

        syncOk()

        job.cancel()
        assertEquals(0, announced)
    }

    // --- the cursor -------------------------------------------------------------------------

    @Test
    fun `the cursor is stored and sent next time`() {
        answer(serverAnswer(cursor = 57))
        syncOk()
        assertEquals(57L, settings.cursor)

        syncOk()

        assertEquals(57L, requests[1].getLong("since"))
    }

    @Test
    fun `hasMore makes another request at once from the new cursor with no records`() {
        seedLocal()
        answer(serverAnswer(cursor = 10, hasMore = true, instruments = listOf(remoteInstrument("EUR", 9_000))))
        answer(serverAnswer(cursor = 20, hasMore = true, instruments = listOf(remoteInstrument("GBP", 9_001))))
        answer(serverAnswer(cursor = 30, hasMore = false, instruments = listOf(remoteInstrument("JPY", 9_002))))

        syncOk()

        assertEquals(3, requests.size)
        assertEquals(listOf(0L, 10L, 20L), requests.map { it.getLong("since") })
        assertTrue(sent(1, "instruments").isEmpty() && sent(1, "accounts").isEmpty())
        assertTrue(sent(2, "instruments").isEmpty() && sent(2, "accounts").isEmpty())
        assertEquals(30L, settings.cursor)
        assertNotNull(localInstrument("JPY"))
        assertNotNull(localInstrument("EUR"))
    }

    @Test
    fun `a cursor that does not advance while there is more stops the loop`() {
        settings.cursor = 10
        repeat(5) { answer(serverAnswer(cursor = 10, hasMore = true)) }

        val result = repository.sync()!!

        assertEquals(BusinessSyncStatus.APPLY_FAILED, result.status)
        assertTrue(requests.size < 5)
    }

    @Test
    fun `the cursor is kept as it was when applying fails, and nothing is written`() {
        settings.cursor = 5
        answer(serverAnswer(cursor = 99, instruments = listOf(remoteInstrument("EUR", 9_000), remoteInstrument("BAD", 9_001, type = "unicorn"))))

        val result = repository.sync()!!

        assertEquals(BusinessSyncStatus.APPLY_FAILED, result.status)
        assertEquals(5L, settings.cursor)
        assertNull(localInstrument("EUR"))
        assertTrue(device.db.serverSyncMetaDao().all().isEmpty())
    }

    @Test
    fun `an answer that is not the protocol fails without touching anything`() {
        settings.cursor = 5
        answer(BusinessSyncReply.Body(JSONObject("""{"hasMore":false}""")))

        val result = repository.sync()!!

        assertEquals(BusinessSyncStatus.APPLY_FAILED, result.status)
        assertEquals(5L, settings.cursor)
    }

    // --- rejected ---------------------------------------------------------------------------

    @Test
    fun `DUPLICATE_NAME is surfaced and the account is neither acknowledged nor lost`() {
        seedLocal()
        answer(serverAnswer(rejected = listOf(rejection("account", "a1", "DUPLICATE_NAME"))))

        val result = syncOk()

        assertEquals(listOf(Rejection("account", "a1", "DUPLICATE_NAME", "DUPLICATE_NAME message")), result.rejected)
        assertEquals(result, settings.lastResult)
        assertEquals("Savings", localAccount("a1")?.name)
        assertEquals(setOf("USD"), device.db.serverSyncMetaDao().all().filter { it.kind == SyncKind.INSTRUMENT }.map { it.id }.toSet())
        assertTrue(device.db.serverSyncMetaDao().all().none { it.kind == SyncKind.ACCOUNT })
    }

    @Test
    fun `a renamed account that was rejected is sent again with its new stamp`() {
        seedLocal()
        answer(serverAnswer(rejected = listOf(rejection("account", "a1", "DUPLICATE_NAME"))))
        syncOk()
        device.now = 9_000
        device.accounts.update(Account("a1", "Savings (mine)", "asset", "USD"))

        syncOk()

        val resent = sent(1, "accounts").single()
        assertEquals("Savings (mine)", resent.getString("name"))
    }

    @Test
    fun `IN_USE restores the record, because the answer holds it again with a newer stamp`() {
        seedLocal()
        syncOk()
        device.now = 9_000
        device.accounts.delete(Account("a1", "Savings", "asset", "USD"))
        answer(
            serverAnswer(
                accounts = listOf(remoteAccount("a1", 99_999, "Savings", "asset", ""","instrumentCode":"USD"""")),
                rejected = listOf(rejection("account", "a1", "IN_USE")),
            )
        )

        val result = syncOk()

        assertEquals("Savings", localAccount("a1")?.name)
        assertFalse(device.meta.getValue(RecordKey(SyncKind.ACCOUNT, "a1")).deleted)
        assertEquals(1, result.rejected.size)
    }

    @Test
    fun `rejections match account ids whatever their case`() {
        seedLocal()
        device.accounts.insert(Account("7B0C5D52-1F0E-4F55-9A53-3F0C7A2D9E11", "Upper", "expense"))
        answer(serverAnswer(rejected = listOf(rejection("account", "7b0c5d52-1f0e-4f55-9a53-3f0c7a2d9e11", "INVALID"))))

        syncOk()

        assertTrue(device.db.serverSyncMetaDao().all().none { it.id.equals("7B0C5D52-1F0E-4F55-9A53-3F0C7A2D9E11", true) })
        assertTrue(device.db.serverSyncMetaDao().all().any { it.id == "a1" })
    }

    @Test
    fun `UNKNOWN_INSTRUMENT and INVALID are surfaced and the rest of the request is applied`() {
        seedLocal()
        answer(
            serverAnswer(
                rejected = listOf(rejection("account", "a1", "UNKNOWN_INSTRUMENT"), rejection("instrument", "USD", "INVALID")),
                instruments = listOf(remoteInstrument("EUR", 9_000)),
            )
        )

        val result = syncOk()

        assertEquals(listOf("UNKNOWN_INSTRUMENT", "INVALID"), result.rejected.map { it.reason })
        assertNotNull(localInstrument("EUR"))
        assertTrue(device.db.serverSyncMetaDao().all().none { it.id == "USD" || it.id == "a1" })
    }

    // --- failures ---------------------------------------------------------------------------

    @Test
    fun `401 stops and asks for a new token`() {
        seedLocal()
        answer(BusinessSyncReply.Http(401))

        val result = repository.sync()!!

        assertEquals(BusinessSyncStatus.TOKEN_REJECTED, result.status)
        assertEquals(1, requests.size)
        assertEquals(result, settings.lastResult)
        assertTrue(device.db.serverSyncMetaDao().all().isEmpty())
    }

    @Test
    fun `400 is a bug of the app and is not retried`() {
        answer(BusinessSyncReply.Http(400))

        val result = repository.sync()!!

        assertEquals(BusinessSyncStatus.BAD_REQUEST, result.status)
        assertEquals(1, requests.size)
    }

    @Test
    fun `a server error or a network error changes nothing and can simply be repeated`() {
        seedLocal()
        settings.cursor = 5
        answer(BusinessSyncReply.Http(503))
        answer(BusinessSyncReply.Failed("Unable to resolve host"))

        val first = repository.sync()!!
        val second = repository.sync()!!

        assertEquals(BusinessSyncStatus.UNAVAILABLE, first.status)
        assertEquals(BusinessSyncStatus.UNAVAILABLE, second.status)
        assertEquals("Unable to resolve host", second.message)
        assertEquals(5L, settings.cursor)
        assertTrue(device.db.serverSyncMetaDao().all().isEmpty())

        syncOk()
        assertEquals(setOf("USD"), sentIds(2, "instruments", "code"))
    }

    @Test
    fun `a failure on a later page keeps what the earlier pages brought`() {
        answer(serverAnswer(cursor = 10, hasMore = true, instruments = listOf(remoteInstrument("EUR", 9_000))))
        answer(BusinessSyncReply.Http(503))

        val result = repository.sync()!!

        assertEquals(BusinessSyncStatus.UNAVAILABLE, result.status)
        assertEquals(10L, settings.cursor)
        assertNotNull(localInstrument("EUR"))
    }

    @Test
    fun `the device id of the server is refused`() {
        repository = BusinessSyncRepository(
            device.tracker, device.sync, device.db.serverSyncMetaDao(), settings, api, deviceId = { "server" }, now = { 5_000 },
        )

        val result = repository.sync()!!

        assertEquals(BusinessSyncStatus.BAD_REQUEST, result.status)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun `without a url or a token nothing is sent`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("business-repo-empty", Context.MODE_PRIVATE).edit().clear().commit()
        val empty = BusinessSyncSettingsStore(context.getSharedPreferences("business-repo-empty", Context.MODE_PRIVATE), FakeSecretCipher())
        repository = BusinessSyncRepository(device.tracker, device.sync, device.db.serverSyncMetaDao(), empty, api, { device.id }, { 5_000 })

        val result = repository.sync()!!

        assertEquals(BusinessSyncStatus.NOT_CONFIGURED, result.status)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun `the result carries the time of the attempt`() {
        answer(BusinessSyncReply.Http(503))

        assertEquals(5_000L, repository.sync()!!.at)
    }

    @Test
    fun `a second synchronisation started while one runs is refused`() {
        var inner: BusinessSyncResult? = BusinessSyncResult(0, BusinessSyncStatus.SYNCED)
        val reentrant = object : BusinessSyncApi {
            override fun post(baseUrl: String, token: String, body: JSONObject): BusinessSyncReply {
                inner = repository.sync()
                return serverAnswer()
            }
        }
        repository = BusinessSyncRepository(
            device.tracker, device.sync, device.db.serverSyncMetaDao(), settings, reentrant, { device.id }, { 5_000 },
        )

        syncOk()

        assertNull(inner)
    }

    @Test
    fun `a JSON array is never sent as null`() {
        syncOk()

        assertTrue(requests[0].get("instruments") is JSONArray)
        assertTrue(requests[0].get("accounts") is JSONArray)
    }
}
