package dev.fitiavana.accounting.features.sync

import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

/** What business-app answered to one request, or why there was no answer. */
sealed interface BusinessSyncReply {
    /** A 200 with its JSON body. */
    data class Body(val json: JSONObject) : BusinessSyncReply

    /** Any other status. */
    data class Http(val code: Int) : BusinessSyncReply

    /** No answer (offline, timeout, TLS failure) or an answer that is not JSON. [message] never holds the token. */
    data class Failed(val message: String) : BusinessSyncReply
}

/** The one route, `POST {baseUrl}/api/sync/v1`. Blocking: call it off the main thread. */
interface BusinessSyncApi {
    fun post(baseUrl: String, token: String, body: JSONObject): BusinessSyncReply
}

class OkHttpBusinessSyncApi(private val client: OkHttpClient) : BusinessSyncApi {
    override fun post(baseUrl: String, token: String, body: JSONObject): BusinessSyncReply {
        val request = try {
            Request.Builder()
                .url(baseUrl.trimEnd('/') + PATH)
                .header("Authorization", "Bearer $token")
                .post(RequestBody.create(JSON, body.toString()))
                .build()
        } catch (e: IllegalArgumentException) {
            return BusinessSyncReply.Failed("The URL is not valid")
        }
        return try {
            client.newCall(request).execute().use { response ->
                if (response.code() != 200) return BusinessSyncReply.Http(response.code())
                BusinessSyncReply.Body(JSONObject(response.body()!!.string()))
            }
        } catch (e: JSONException) {
            BusinessSyncReply.Failed("The server did not answer with JSON")
        } catch (e: IOException) {
            BusinessSyncReply.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    companion object {
        const val PATH = "/api/sync/v1"
        private val JSON = MediaType.parse("application/json; charset=utf-8")
    }
}
