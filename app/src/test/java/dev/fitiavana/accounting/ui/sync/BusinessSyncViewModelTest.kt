package dev.fitiavana.accounting.ui.sync

import android.content.Context
import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import androidx.test.core.app.ApplicationProvider
import dev.fitiavana.accounting.features.crypto.SecretCipher
import dev.fitiavana.accounting.features.sync.BusinessSyncApi
import dev.fitiavana.accounting.features.sync.BusinessSyncReply
import dev.fitiavana.accounting.features.sync.BusinessSyncRepository
import dev.fitiavana.accounting.features.sync.BusinessSyncSettingsStore
import dev.fitiavana.accounting.features.sync.BusinessSyncStatus
import dev.fitiavana.accounting.features.sync.SyncDevice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [21])
class BusinessSyncViewModelTest {
    @get:Rule
    val instantTaskExecutorRule = InstantTaskExecutorRule()

    private class FakeSecretCipher : SecretCipher {
        override fun seal(plain: String): String = plain.reversed()
        override fun open(sealed: String): String? = sealed.reversed()
    }

    private val token = "bza_" + "A1b2C3d4E5".repeat(4) + "xyz"
    private val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
    private lateinit var device: SyncDevice
    private lateinit var settings: BusinessSyncSettingsStore
    private var reply: BusinessSyncReply = BusinessSyncReply.Body(JSONObject("""{"cursor":1,"hasMore":false}"""))
    private var requests = 0

    @Before
    fun setUp() {
        device = SyncDevice("3f9a")
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("business-vm-test", Context.MODE_PRIVATE).edit().clear().commit()
        settings = BusinessSyncSettingsStore(context.getSharedPreferences("business-vm-test", Context.MODE_PRIVATE), FakeSecretCipher())
    }

    @After
    fun tearDown() {
        scope.cancel()
        device.close()
    }

    private fun viewModel(supported: Boolean = true): BusinessSyncViewModel {
        val repository = BusinessSyncRepository(
            device.tracker, device.sync, device.db.serverSyncMetaDao(), settings,
            object : BusinessSyncApi {
                override fun post(baseUrl: String, token: String, body: JSONObject): BusinessSyncReply {
                    requests++
                    return reply
                }
            },
            { device.id },
        )
        return BusinessSyncViewModel(repository, settings, supported, scope, Dispatchers.Unconfined)
    }

    private fun BusinessSyncViewModel.current() = state.value!!

    private fun BusinessSyncViewModel.configure() {
        saveUrl("https://biz.example.com")
        saveToken(token)
    }

    @Test
    fun `a new screen has nothing and cannot sync`() {
        val state = viewModel().current()

        assertNull(state.apiUrl)
        assertNull(state.tokenPreview)
        assertFalse(state.canSync)
    }

    @Test
    fun `an https url is saved at once`() {
        val viewModel = viewModel()

        viewModel.saveUrl("https://biz.example.com/")

        assertEquals("https://biz.example.com", viewModel.current().apiUrl)
        assertFalse(viewModel.current().cleartext)
        assertNull(viewModel.current().pendingCleartextUrl)
        assertEquals("https://biz.example.com", settings.apiUrl)
    }

    @Test
    fun `an invalid url is flagged and not saved`() {
        val viewModel = viewModel()

        viewModel.saveUrl("biz")

        assertTrue(viewModel.current().urlInvalid)
        assertNull(settings.apiUrl)
    }

    @Test
    fun `an http url waits for the warning to be accepted`() {
        val viewModel = viewModel()

        viewModel.saveUrl("http://192.168.1.10:8080")

        assertEquals("http://192.168.1.10:8080", viewModel.current().pendingCleartextUrl)
        assertNull(viewModel.current().apiUrl)
        assertNull(settings.apiUrl)
    }

    @Test
    fun `accepting the warning saves the http url and the screen notes it is not encrypted`() {
        val viewModel = viewModel()
        viewModel.saveUrl("http://192.168.1.10:8080")

        viewModel.confirmCleartext()

        assertEquals("http://192.168.1.10:8080", viewModel.current().apiUrl)
        assertTrue(viewModel.current().cleartext)
        assertNull(viewModel.current().pendingCleartextUrl)
    }

    @Test
    fun `declining the warning saves nothing`() {
        val viewModel = viewModel()
        viewModel.saveUrl("http://192.168.1.10:8080")

        viewModel.cancelCleartext()

        assertNull(viewModel.current().pendingCleartextUrl)
        assertNull(settings.apiUrl)
    }

    @Test
    fun `a valid token is saved and only its first 8 characters are shown`() {
        val viewModel = viewModel()

        viewModel.saveToken(token)

        assertEquals(token.take(8), viewModel.current().tokenPreview)
        assertEquals(token, settings.token)
        assertFalse(viewModel.current().toString().contains(token))
    }

    @Test
    fun `an invalid token is flagged and the old one kept`() {
        val viewModel = viewModel()
        viewModel.saveToken(token)

        viewModel.saveToken("nope")

        assertTrue(viewModel.current().tokenInvalid)
        assertEquals(token.take(8), viewModel.current().tokenPreview)
        viewModel.saveToken(token)
        assertFalse(viewModel.current().tokenInvalid)
    }

    @Test
    fun `Sync now runs a synchronisation and shows its result`() {
        val viewModel = viewModel()
        viewModel.configure()

        viewModel.syncNow()

        assertEquals(1, requests)
        assertEquals(BusinessSyncStatus.SYNCED, viewModel.current().lastResult?.status)
        assertFalse(viewModel.current().syncing)
    }

    @Test
    fun `a rejected token is shown as the result`() {
        reply = BusinessSyncReply.Http(401)
        val viewModel = viewModel()
        viewModel.configure()

        viewModel.syncNow()

        assertEquals(BusinessSyncStatus.TOKEN_REJECTED, viewModel.current().lastResult?.status)
    }

    @Test
    fun `Sync now does nothing until the url and the token are set`() {
        val viewModel = viewModel()
        viewModel.saveUrl("https://biz.example.com")

        viewModel.syncNow()

        assertEquals(0, requests)
    }

    @Test
    fun `the last result is still shown when the screen is opened again`() {
        val first = viewModel()
        first.configure()
        first.syncNow()

        assertEquals(BusinessSyncStatus.SYNCED, viewModel().current().lastResult?.status)
    }

    @Test
    fun `below Android 6 nothing can be saved or synced`() {
        val viewModel = viewModel(supported = false)

        viewModel.configure()
        viewModel.syncNow()

        assertFalse(viewModel.current().supported)
        assertNull(settings.apiUrl)
        assertNull(settings.token)
        assertEquals(0, requests)
    }
}
