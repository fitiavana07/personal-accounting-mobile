package dev.fitiavana.accounting.ui.sync

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.ViewModelProvider
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import dev.fitiavana.accounting.AppContainer
import dev.fitiavana.accounting.R
import dev.fitiavana.accounting.ui.common.UiUtils

/**
 * Sync with business-app: the API URL, the API token (only its first characters are shown once
 * saved), Sync now, and how the last attempt went. Needs Android 6.0 (the token is sealed).
 */
class BusinessSyncActivity : AppCompatActivity() {

    companion object {
        fun intent(context: Context): Intent = Intent(context, BusinessSyncActivity::class.java)
    }

    private lateinit var viewModel: BusinessSyncViewModel
    private var cleartextDialog: AlertDialog? = null
    private var shownUrl: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_business_sync)

        UiUtils.setupActionBar(this)
        title = getString(R.string.action_business_sync)

        val container = AppContainer.getInstance(this)
        viewModel = ViewModelProvider(
            this,
            BusinessSyncViewModelFactory(container.businessSyncRepository, container.businessSyncSettings)
        ).get(BusinessSyncViewModel::class.java)

        val urlInput = findViewById<TextInputEditText>(R.id.edit_biz_url)
        val tokenInput = findViewById<TextInputEditText>(R.id.edit_biz_token)

        val saveUrl = { viewModel.saveUrl(urlInput.text.toString()) }
        findViewById<View>(R.id.button_biz_save_url).setOnClickListener { saveUrl() }
        urlInput.setOnEditorActionListener { _, actionId, _ ->
            (actionId == EditorInfo.IME_ACTION_DONE).also { if (it) saveUrl() }
        }
        val saveToken = {
            viewModel.saveToken(tokenInput.text.toString())
            // The token is a secret: once saved it is not kept in the field.
            if (!viewModel.state.value!!.tokenInvalid) tokenInput.text?.clear()
        }
        findViewById<View>(R.id.button_biz_save_token).setOnClickListener { saveToken() }
        tokenInput.setOnEditorActionListener { _, actionId, _ ->
            (actionId == EditorInfo.IME_ACTION_DONE).also { if (it) saveToken() }
        }
        findViewById<View>(R.id.button_biz_sync_now).setOnClickListener { viewModel.syncNow() }

        viewModel.state.observe(this) { state ->
            findViewById<View>(R.id.text_biz_unsupported).visibility = visible(!state.supported)
            listOf(urlInput, tokenInput, findViewById<View>(R.id.button_biz_save_url), findViewById<View>(R.id.button_biz_save_token))
                .forEach { it.isEnabled = state.supported }

            // Show the saved URL, but never overwrite what the user is typing: only when it changed.
            if (state.apiUrl != shownUrl) {
                shownUrl = state.apiUrl
                urlInput.setText(state.apiUrl.orEmpty())
            }
            findViewById<TextInputLayout>(R.id.layout_biz_url).error =
                if (state.urlInvalid) getString(R.string.biz_sync_url_error) else null
            findViewById<View>(R.id.text_biz_cleartext_note).visibility = visible(state.cleartext)

            findViewById<TextView>(R.id.text_biz_token_current).text =
                state.tokenPreview?.let { getString(R.string.biz_sync_token_current, it) } ?: getString(R.string.biz_sync_token_none)
            findViewById<TextInputLayout>(R.id.layout_biz_token).error =
                if (state.tokenInvalid) getString(R.string.biz_sync_token_error) else null

            findViewById<MaterialButton>(R.id.button_biz_sync_now).apply {
                isEnabled = state.canSync
                text = getString(if (state.syncing) R.string.biz_sync_syncing else R.string.biz_sync_now)
            }
            findViewById<TextView>(R.id.text_biz_result).text = BusinessSyncResultFormatter.status(this, state.lastResult)
            val rejected = BusinessSyncResultFormatter.rejected(this, state.lastResult?.rejected.orEmpty())
            findViewById<TextView>(R.id.text_biz_rejected).apply {
                text = rejected
                visibility = visible(rejected.isNotEmpty())
            }

            showCleartextWarning(state.pendingCleartextUrl)
        }
    }

    /** The token travels unencrypted over http: the user accepts that before the URL is saved. */
    private fun showCleartextWarning(url: String?) {
        if (url == null) {
            cleartextDialog?.dismiss()
            cleartextDialog = null
        } else if (cleartextDialog?.isShowing != true) {
            cleartextDialog = AlertDialog.Builder(this)
                .setTitle(R.string.biz_sync_cleartext_title)
                .setMessage(getString(R.string.biz_sync_cleartext_note) + "\n\n" + url)
                .setPositiveButton(R.string.biz_sync_cleartext_confirm) { _, _ -> viewModel.confirmCleartext() }
                .setNegativeButton(android.R.string.cancel) { _, _ -> viewModel.cancelCleartext() }
                .setOnCancelListener { viewModel.cancelCleartext() }
                .show()
        }
    }

    private fun visible(show: Boolean) = if (show) View.VISIBLE else View.GONE

    override fun onDestroy() {
        cleartextDialog?.dismiss()
        super.onDestroy()
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }
}
