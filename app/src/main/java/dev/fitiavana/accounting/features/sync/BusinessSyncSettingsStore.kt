package dev.fitiavana.accounting.features.sync

import android.content.SharedPreferences
import dev.fitiavana.accounting.features.crypto.SecretCipher
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

enum class BusinessSyncStatus { SYNCED, NOT_CONFIGURED, TOKEN_REJECTED, BAD_REQUEST, UNAVAILABLE, APPLY_FAILED }

/** How the last attempt went; [rejected] lists the records business-app did not take. */
data class BusinessSyncResult(
    val at: Long,
    val status: BusinessSyncStatus,
    val rejected: List<Rejection> = emptyList(),
    val message: String? = null,
)

/**
 * Device-local business-app settings: the base URL, the API token (sealed, it is a secret), the
 * cursor the server gave and the last result. Never synced nor backed up (see the backup rules).
 */
class BusinessSyncSettingsStore(
    private val prefs: SharedPreferences,
    private val secrets: SecretCipher,
) {
    val apiUrl: String? get() = prefs.getString(API_URL, null)

    /** The token, or null when none was entered or it can no longer be opened. */
    val token: String? get() = prefs.getString(TOKEN, null)?.let(secrets::open)

    /** Only the first characters, which is all the screen shows once the token is entered. */
    val tokenPreview: String? get() = token?.take(PREVIEW_LENGTH)

    var cursor: Long
        get() = prefs.getLong(CURSOR, 0L)
        set(value) = edit { putLong(CURSOR, value) }

    var lastResult: BusinessSyncResult?
        get() = prefs.getString(LAST_RESULT, null)?.let(::decode)
        set(value) = edit { if (value == null) remove(LAST_RESULT) else putString(LAST_RESULT, encode(value)) }

    /** False, and nothing is stored, when [input] is not a base URL. */
    fun setApiUrl(input: String): Boolean {
        val url = normaliseUrl(input) ?: return false
        edit { putString(API_URL, url) }
        return true
    }

    /** False, and nothing is stored, when [input] does not look like a token. */
    fun setToken(input: String): Boolean {
        val value = input.trim()
        if (!isValidToken(value)) return false
        edit { putString(TOKEN, secrets.seal(value)) }
        return true
    }

    /** Forgets everything: the URL, the token, the cursor and the last result. */
    fun clear() = edit { clear() }

    // commit(): do not rely on the asynchronous write, the cursor must not be lost with the data it covers.
    private fun edit(change: SharedPreferences.Editor.() -> Unit) {
        prefs.edit().apply(change).commit()
    }

    private fun encode(result: BusinessSyncResult) = JSONObject().apply {
        put("at", result.at)
        put("status", result.status.name)
        if (result.message != null) put("message", result.message)
        put("rejected", JSONArray().also { array ->
            result.rejected.forEach {
                array.put(
                    JSONObject().put("kind", it.kind).put("id", it.id).put("reason", it.reason).put("message", it.message)
                )
            }
        })
    }.toString()

    private fun decode(text: String): BusinessSyncResult? = try {
        val json = JSONObject(text)
        val rejected = json.getJSONArray("rejected")
        BusinessSyncResult(
            at = json.getLong("at"),
            status = BusinessSyncStatus.valueOf(json.getString("status")),
            rejected = (0 until rejected.length()).map {
                val item = rejected.getJSONObject(it)
                Rejection(item.getString("kind"), item.getString("id"), item.getString("reason"), item.getString("message"))
            },
            message = if (json.has("message")) json.getString("message") else null,
        )
    } catch (e: JSONException) {
        null
    } catch (e: IllegalArgumentException) {
        null
    }

    companion object {
        const val PREFS_NAME = "business_sync"
        const val PREVIEW_LENGTH = 8
        private const val API_URL = "api_url"
        private const val TOKEN = "token"
        private const val CURSOR = "cursor"
        private const val LAST_RESULT = "last_result"

        private val URL = Regex("^(https?)://([A-Za-z0-9.-]+|\\[[0-9A-Fa-f:]+])(:[0-9]{1,5})?/*$", RegexOption.IGNORE_CASE)
        private val TOKEN_FORMAT = Regex("^bza_[A-Za-z0-9_-]{43}$")

        /** `scheme://host[:port]` without a trailing slash, or null when [input] is not an http(s) base URL. */
        fun normaliseUrl(input: String): String? {
            val match = URL.matchEntire(input.trim()) ?: return null
            val (scheme, host, port) = match.destructured
            return scheme.lowercase() + "://" + host + port
        }

        fun isCleartext(url: String): Boolean = url.startsWith("http://", ignoreCase = true)

        fun isValidToken(input: String): Boolean = TOKEN_FORMAT.matches(input)
    }
}
