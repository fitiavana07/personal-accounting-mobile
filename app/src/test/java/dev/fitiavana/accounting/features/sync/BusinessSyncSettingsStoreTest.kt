package dev.fitiavana.accounting.features.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.fitiavana.accounting.features.crypto.SecretCipher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [21])
class BusinessSyncSettingsStoreTest {
    /** Reverses the text: reversible, and visibly not the plain token. */
    private class FakeSecretCipher : SecretCipher {
        var lost = false
        override fun seal(plain: String): String = plain.reversed()
        override fun open(sealed: String): String? = if (lost) null else sealed.reversed()
    }

    private val token = "bza_" + "A1b2C3d4E5".repeat(4) + "xyz"
    private lateinit var context: Context
    private val cipher = FakeSecretCipher()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("business-sync-test", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun store() = BusinessSyncSettingsStore(
        context.getSharedPreferences("business-sync-test", Context.MODE_PRIVATE), cipher
    )

    @Test
    fun `a new store has nothing`() {
        val store = store()

        assertNull(store.apiUrl)
        assertNull(store.token)
        assertNull(store.tokenPreview)
        assertNull(store.lastResult)
        assertEquals(0L, store.cursor)
    }

    @Test
    fun `the token is valid when it is bza_ followed by 43 characters`() {
        assertEquals(47, token.length)
        assertTrue(BusinessSyncSettingsStore.isValidToken(token))
        assertTrue(BusinessSyncSettingsStore.isValidToken("bza_" + "a-_".repeat(14) + "a"))
        assertFalse(BusinessSyncSettingsStore.isValidToken(token.drop(1)))
        assertFalse(BusinessSyncSettingsStore.isValidToken(token + "x"))
        assertFalse(BusinessSyncSettingsStore.isValidToken("xyz_" + token.drop(4)))
        assertFalse(BusinessSyncSettingsStore.isValidToken("bza_" + "!".repeat(43)))
        assertFalse(BusinessSyncSettingsStore.isValidToken(""))
    }

    @Test
    fun `a valid token is stored and read back`() {
        val store = store()

        assertTrue(store.setToken("  $token\n"))

        assertEquals(token, store().token)
    }

    @Test
    fun `an invalid token is refused and changes nothing`() {
        val store = store()
        store.setToken(token)

        assertFalse(store.setToken("nope"))

        assertEquals(token, store.token)
    }

    @Test
    fun `the token is sealed in the preferences`() {
        store().setToken(token)

        val file = File(context.applicationInfo.dataDir, "shared_prefs/business-sync-test.xml")
        assertTrue(file.exists())
        assertFalse(file.readText().contains(token))
    }

    @Test
    fun `the preview is the first 8 characters`() {
        store().setToken(token)

        assertEquals(token.take(8), store().tokenPreview)
        assertEquals("bza_A1b2", store().tokenPreview)
    }

    @Test
    fun `a token that cannot be opened reads as missing`() {
        store().setToken(token)
        cipher.lost = true

        assertNull(store().token)
        assertNull(store().tokenPreview)
    }

    @Test
    fun `urls are normalised to scheme host and port`() {
        val normalise = BusinessSyncSettingsStore::normaliseUrl
        assertEquals("https://biz.example.com", normalise("https://biz.example.com"))
        assertEquals("https://biz.example.com", normalise("  https://biz.example.com/ \n"))
        assertEquals("http://192.168.1.10:8080", normalise("http://192.168.1.10:8080"))
        assertEquals("http://192.168.1.10:8080", normalise("http://192.168.1.10:8080//"))
        assertEquals("https://biz.example.com", normalise("HTTPS://biz.example.com"))
    }

    @Test
    fun `things that are not a base url are refused`() {
        val normalise = BusinessSyncSettingsStore::normaliseUrl
        assertNull(normalise(""))
        assertNull(normalise("biz.example.com"))
        assertNull(normalise("ftp://biz.example.com"))
        assertNull(normalise("https://"))
        assertNull(normalise("https://biz.example.com/api/sync/v1"))
        assertNull(normalise("https://biz.example.com?x=1"))
        assertNull(normalise("https://user:pw@biz.example.com"))
        assertNull(normalise("https://bad host"))
    }

    @Test
    fun `only http is cleartext`() {
        assertTrue(BusinessSyncSettingsStore.isCleartext("http://192.168.1.10:8080"))
        assertTrue(BusinessSyncSettingsStore.isCleartext("HTTP://biz.local"))
        assertFalse(BusinessSyncSettingsStore.isCleartext("https://biz.example.com"))
    }

    @Test
    fun `the url is stored normalised`() {
        val store = store()

        assertTrue(store.setApiUrl("http://192.168.1.10:8080/"))

        assertEquals("http://192.168.1.10:8080", store().apiUrl)
    }

    @Test
    fun `an invalid url is refused and changes nothing`() {
        val store = store()
        store.setApiUrl("https://biz.example.com")

        assertFalse(store.setApiUrl("nonsense"))

        assertEquals("https://biz.example.com", store.apiUrl)
    }

    @Test
    fun `the cursor is kept`() {
        store().cursor = 57

        assertEquals(57L, store().cursor)
    }

    @Test
    fun `the last result is kept with its rejections`() {
        val result = BusinessSyncResult(
            at = 1000,
            status = BusinessSyncStatus.SYNCED,
            rejected = listOf(Rejection("account", "7b0c", "DUPLICATE_NAME", "An account named 'Savings' already exists")),
        )

        store().lastResult = result

        assertEquals(result, store().lastResult)
    }

    @Test
    fun `clear forgets everything`() {
        val store = store()
        store.setApiUrl("https://biz.example.com")
        store.setToken(token)
        store.cursor = 9
        store.lastResult = BusinessSyncResult(1, BusinessSyncStatus.SYNCED)

        store.clear()

        assertNull(store().apiUrl)
        assertNull(store().token)
        assertEquals(0L, store().cursor)
        assertNull(store().lastResult)
    }

    @Test
    fun `a failed result keeps its message and can be cleared`() {
        val store = store()
        store.lastResult = BusinessSyncResult(5, BusinessSyncStatus.UNAVAILABLE, message = "HTTP 503")
        assertEquals("HTTP 503", store().lastResult?.message)

        store.lastResult = null

        assertNull(store().lastResult)
    }
}
