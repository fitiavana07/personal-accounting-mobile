package dev.fitiavana.accounting.ui.sync

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import dev.fitiavana.accounting.features.crypto.isSecretSealingSupported
import dev.fitiavana.accounting.features.sync.BusinessSyncRepository
import dev.fitiavana.accounting.features.sync.BusinessSyncResult
import dev.fitiavana.accounting.features.sync.BusinessSyncSettingsStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Everything the Sync with business-app screen shows. The token itself is never in it, only its first characters. */
data class BusinessSyncScreenState(
    /** False below Android 6.0, where the token cannot be sealed. */
    val supported: Boolean,
    val apiUrl: String? = null,
    val tokenPreview: String? = null,
    /** The saved URL is plain http: the screen says the exchange is not encrypted. */
    val cleartext: Boolean = false,
    /** An http URL waiting for the user to accept the warning before it is saved. */
    val pendingCleartextUrl: String? = null,
    val urlInvalid: Boolean = false,
    val tokenInvalid: Boolean = false,
    val syncing: Boolean = false,
    val lastResult: BusinessSyncResult? = null,
) {
    val canSync: Boolean get() = supported && apiUrl != null && tokenPreview != null && !syncing
}

/** The Sync with business-app screen's logic: the URL, the token, and Sync now. */
class BusinessSyncViewModel(
    private val repository: BusinessSyncRepository,
    private val settings: BusinessSyncSettingsStore,
    supported: Boolean,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private val mutableState = MutableLiveData(BusinessSyncScreenState(supported).fromSettings())

    val state: LiveData<BusinessSyncScreenState> = mutableState

    private fun update(change: (BusinessSyncScreenState) -> BusinessSyncScreenState) {
        mutableState.value = change(mutableState.value!!)
    }

    private fun BusinessSyncScreenState.fromSettings() = copy(
        apiUrl = settings.apiUrl,
        tokenPreview = settings.tokenPreview,
        cleartext = settings.apiUrl?.let(BusinessSyncSettingsStore::isCleartext) == true,
        lastResult = settings.lastResult,
    )

    /** An http URL is only saved once [confirmCleartext] is called. */
    fun saveUrl(input: String) {
        if (!mutableState.value!!.supported) return
        val url = BusinessSyncSettingsStore.normaliseUrl(input)
        when {
            url == null -> update { it.copy(urlInvalid = true, pendingCleartextUrl = null) }
            BusinessSyncSettingsStore.isCleartext(url) -> update { it.copy(urlInvalid = false, pendingCleartextUrl = url) }
            else -> store(url)
        }
    }

    fun confirmCleartext() {
        mutableState.value!!.pendingCleartextUrl?.let(::store)
    }

    fun cancelCleartext() = update { it.copy(pendingCleartextUrl = null) }

    private fun store(url: String) {
        settings.setApiUrl(url)
        update { it.copy(urlInvalid = false, pendingCleartextUrl = null).fromSettings() }
    }

    fun saveToken(input: String) {
        if (!mutableState.value!!.supported) return
        if (settings.setToken(input)) update { it.copy(tokenInvalid = false).fromSettings() }
        else update { it.copy(tokenInvalid = true) }
    }

    /** Re-reads the settings, as the last attempt may have been made by something else. */
    fun refresh() = update { it.fromSettings() }

    fun syncNow() {
        if (!mutableState.value!!.canSync) return
        update { it.copy(syncing = true) }
        scope.launch {
            withContext(io) { repository.sync() }
            update { it.copy(syncing = false).fromSettings() }
        }
    }

    override fun onCleared() = scope.cancel()
}

class BusinessSyncViewModelFactory(
    private val repository: BusinessSyncRepository,
    private val settings: BusinessSyncSettingsStore,
    private val supported: Boolean = isSecretSealingSupported(),
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        @Suppress("UNCHECKED_CAST")
        return BusinessSyncViewModel(repository, settings, supported) as T
    }
}
