package dev.fitiavana.accounting.features.sync

import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [21])
class OkHttpBusinessSyncApiTest {
    private val token = "bza_" + "x".repeat(43)

    private class Fake(private val answer: (Request) -> Response) : Interceptor {
        val requests = mutableListOf<Request>()
        override fun intercept(chain: Interceptor.Chain): Response {
            requests += chain.request()
            return answer(chain.request())
        }
    }

    private fun reply(request: Request, code: Int, body: String) = Response.Builder()
        .request(request).protocol(Protocol.HTTP_1_1).code(code).message("m")
        .body(ResponseBody.create(MediaType.parse("application/json"), body)).build()

    private fun api(fake: Fake) = OkHttpBusinessSyncApi(OkHttpClient.Builder().addInterceptor(fake).build())

    @Test
    fun `posts the JSON to the sync route with the bearer token`() {
        val fake = Fake { reply(it, 200, """{"cursor":1}""") }

        api(fake).post("https://biz.example.com", token, JSONObject().put("since", 0))

        val request = fake.requests.single()
        assertEquals("POST", request.method())
        assertEquals("https://biz.example.com/api/sync/v1", request.url().toString())
        assertEquals("Bearer $token", request.header("Authorization"))
        val sent = Buffer().also { request.body()!!.writeTo(it) }.readUtf8()
        assertEquals(0, JSONObject(sent).getInt("since"))
        assertEquals("application/json; charset=utf-8", request.body()!!.contentType().toString())
    }

    @Test
    fun `plain http and a port are reached as given`() {
        val fake = Fake { reply(it, 200, "{}") }

        api(fake).post("http://192.168.1.10:8080", token, JSONObject())

        assertEquals("http://192.168.1.10:8080/api/sync/v1", fake.requests.single().url().toString())
    }

    @Test
    fun `a 200 gives its JSON body`() {
        val fake = Fake { reply(it, 200, """{"cursor":57,"hasMore":false}""") }

        val result = api(fake).post("https://biz.example.com", token, JSONObject())

        assertEquals(57, (result as BusinessSyncReply.Body).json.getInt("cursor"))
    }

    @Test
    fun `other statuses are reported by code`() {
        for (code in listOf(400, 401, 500, 503)) {
            val fake = Fake { reply(it, code, "oops") }

            val result = api(fake).post("https://biz.example.com", token, JSONObject())

            assertEquals(BusinessSyncReply.Http(code), result)
        }
    }

    @Test
    fun `a network error is a failure and never holds the token`() {
        val fake = Fake { throw IOException("Unable to resolve host biz.example.com") }

        val result = api(fake).post("https://biz.example.com", token, JSONObject()) as BusinessSyncReply.Failed

        assertTrue(result.message.contains("biz.example.com"))
        assertFalse(result.message.contains(token))
    }

    @Test
    fun `a 200 that is not JSON is a failure`() {
        val fake = Fake { reply(it, 200, "<html>proxy login</html>") }

        assertTrue(api(fake).post("https://biz.example.com", token, JSONObject()) is BusinessSyncReply.Failed)
    }

    @Test
    fun `a url that cannot be requested is a failure`() {
        val fake = Fake { reply(it, 200, "{}") }

        assertTrue(api(fake).post("not a url", token, JSONObject()) is BusinessSyncReply.Failed)
    }
}
