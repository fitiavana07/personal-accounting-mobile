package dev.fitiavana.accounting.ui.sync

import android.os.Looper
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.test.core.app.ApplicationProvider
import dev.fitiavana.accounting.AppContainer
import dev.fitiavana.accounting.R
import dev.fitiavana.accounting.features.sync.BusinessSyncResult
import dev.fitiavana.accounting.features.sync.BusinessSyncStatus
import dev.fitiavana.accounting.features.sync.Rejection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23])
class BusinessSyncActivityTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val settings get() = AppContainer.getInstance(context).businessSyncSettings
    private val token = "bza_" + "A1b2C3d4E5".repeat(4) + "xyz"

    @Before
    fun setUp() {
        // The container is shared by every test in the run.
        settings.clear()
    }

    private fun launch(): BusinessSyncActivity =
        Robolectric.buildActivity(BusinessSyncActivity::class.java, BusinessSyncActivity.intent(context)).setup().get().also {
            shadowOf(Looper.getMainLooper()).idle()
        }

    private fun BusinessSyncActivity.view(id: Int) = findViewById<View>(id)

    private fun BusinessSyncActivity.text(id: Int) = findViewById<TextView>(id).text.toString()

    private fun BusinessSyncActivity.click(id: Int) {
        view(id).performClick()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun BusinessSyncActivity.type(id: Int, value: String) = findViewById<EditText>(id).setText(value)

    @Test
    fun `the title names the screen`() {
        assertEquals(context.getString(R.string.action_business_sync), launch().title.toString())
    }

    @Test
    fun `a new screen has Sync now disabled and no result`() {
        val activity = launch()

        assertFalse(activity.view(R.id.button_biz_sync_now).isEnabled)
        assertEquals(context.getString(R.string.biz_sync_never), activity.text(R.id.text_biz_result))
        assertEquals(View.GONE, activity.view(R.id.text_biz_unsupported).visibility)
        assertEquals(View.GONE, activity.view(R.id.text_biz_cleartext_note).visibility)
    }

    @Test
    fun `saving an https url stores it`() {
        val activity = launch()

        activity.type(R.id.edit_biz_url, "https://biz.example.com/")
        activity.click(R.id.button_biz_save_url)

        assertEquals("https://biz.example.com", settings.apiUrl)
        assertEquals("https://biz.example.com", activity.text(R.id.edit_biz_url))
    }

    @Test
    fun `an invalid url shows an error and is not stored`() {
        val activity = launch()

        activity.type(R.id.edit_biz_url, "biz.example.com")
        activity.click(R.id.button_biz_save_url)

        assertNull(settings.apiUrl)
        assertNotNull(activity.findViewById<com.google.android.material.textfield.TextInputLayout>(R.id.layout_biz_url).error)
    }

    @Test
    fun `an http url asks first and is stored once accepted`() {
        val activity = launch()
        activity.type(R.id.edit_biz_url, "http://192.168.1.10:8080")

        activity.click(R.id.button_biz_save_url)

        val dialog = (ShadowDialog.getLatestDialog() as AlertDialog)
        assertTrue(dialog.isShowing)
        assertNull(settings.apiUrl)

        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals("http://192.168.1.10:8080", settings.apiUrl)
        assertEquals(View.VISIBLE, activity.view(R.id.text_biz_cleartext_note).visibility)
    }

    @Test
    fun `declining the http warning stores nothing`() {
        val activity = launch()
        activity.type(R.id.edit_biz_url, "http://192.168.1.10:8080")
        activity.click(R.id.button_biz_save_url)

        (ShadowDialog.getLatestDialog() as AlertDialog).getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()

        assertNull(settings.apiUrl)
        assertEquals(View.GONE, activity.view(R.id.text_biz_cleartext_note).visibility)
    }

    @Test
    fun `a saved token is shown as its first 8 characters only and the field is cleared`() {
        val activity = launch()

        activity.type(R.id.edit_biz_token, token)
        activity.click(R.id.button_biz_save_token)

        assertEquals(token, settings.token)
        assertEquals(context.getString(R.string.biz_sync_token_current, token.take(8)), activity.text(R.id.text_biz_token_current))
        assertEquals("", activity.text(R.id.edit_biz_token))
        assertFalse(activity.text(R.id.text_biz_token_current).contains(token))
    }

    @Test
    fun `an invalid token shows an error`() {
        val activity = launch()

        activity.type(R.id.edit_biz_token, "nope")
        activity.click(R.id.button_biz_save_token)

        assertNull(settings.token)
        assertNotNull(activity.findViewById<com.google.android.material.textfield.TextInputLayout>(R.id.layout_biz_token).error)
    }

    @Test
    fun `Sync now is enabled once the url and the token are saved`() {
        settings.setApiUrl("https://biz.example.com")
        settings.setToken(token)

        assertTrue(launch().view(R.id.button_biz_sync_now).isEnabled)
    }

    @Test
    fun `the last result is shown when the screen opens`() {
        settings.lastResult = BusinessSyncResult(1_700_000_000_000, BusinessSyncStatus.TOKEN_REJECTED)

        assertEquals(context.getString(R.string.biz_sync_status_token_rejected), launch().text(R.id.text_biz_result))
    }

    @Test
    fun `a failure shows its message`() {
        settings.lastResult = BusinessSyncResult(1, BusinessSyncStatus.UNAVAILABLE, message = "HTTP 503")

        assertTrue(launch().text(R.id.text_biz_result).contains("HTTP 503"))
    }

    @Test
    fun `rejected records are listed with what to do about them`() {
        settings.lastResult = BusinessSyncResult(
            1_700_000_000_000, BusinessSyncStatus.SYNCED,
            rejected = listOf(Rejection("account", "7b0c", "DUPLICATE_NAME", "An account named 'Savings' already exists")),
        )

        val activity = launch()

        assertEquals(View.VISIBLE, activity.view(R.id.text_biz_rejected).visibility)
        val shown = activity.text(R.id.text_biz_rejected)
        assertTrue(shown.contains("An account named 'Savings' already exists"))
        assertTrue(shown.contains(context.getString(R.string.biz_sync_rejected_duplicate_name, "").trim()))
    }

    @Test
    fun `no rejected records hides the list`() {
        settings.lastResult = BusinessSyncResult(1, BusinessSyncStatus.SYNCED)

        assertEquals(View.GONE, launch().view(R.id.text_biz_rejected).visibility)
    }

    @Test
    @Config(sdk = [21])
    fun `below Android 6 the screen says it is unavailable and nothing can be saved`() {
        val activity = launch()

        assertEquals(View.VISIBLE, activity.view(R.id.text_biz_unsupported).visibility)
        assertFalse(activity.view(R.id.button_biz_save_token).isEnabled)
        assertFalse(activity.view(R.id.button_biz_save_url).isEnabled)
        assertFalse(activity.view(R.id.button_biz_sync_now).isEnabled)
    }
}
