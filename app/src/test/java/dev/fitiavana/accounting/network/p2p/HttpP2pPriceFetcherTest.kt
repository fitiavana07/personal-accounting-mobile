package dev.fitiavana.accounting.network.p2p

import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [21])
class HttpP2pPriceFetcherTest {

    private val requestedUrls = mutableListOf<String>()
    private val searchedRows = mutableListOf<Int>()

    private fun fetcher(searchJson: String, details: Map<String, String?>, rows: Int = 3) =
        fetcher({ searchJson }, details, rows)

    /**
     * Serves [searchJson] (given the requested row count) for the search endpoint and [details]
     * (advNo -> JSON, or an error) for ad details.
     */
    private fun fetcher(
        searchJson: (Int) -> String,
        details: Map<String, String?>,
        rows: Int = 3
    ): HttpP2pPriceFetcher {
        val interceptor = Interceptor { chain ->
            val url = chain.request().url().toString()
            requestedUrls += url
            val (code, body) = when {
                url == BinanceP2pApi.URL -> {
                    val buffer = Buffer()
                    chain.request().body()!!.writeTo(buffer)
                    val requested = JSONObject(buffer.readUtf8()).getInt("rows")
                    searchedRows += requested
                    200 to searchJson(requested)
                }
                else -> {
                    val json = details[url.substringAfterLast('/')]
                    if (json == null) 500 to "" else 200 to json
                }
            }
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("test")
                .body(ResponseBody.create(MediaType.parse("application/json"), body))
                .build()
        }
        return HttpP2pPriceFetcher(rows = rows, client = OkHttpClient.Builder().addInterceptor(interceptor).build())
    }

    private fun search(vararg advNoPrice: Pair<String, String>): String =
        """{"code":"000000","data":[${advNoPrice.joinToString(",") {
            """{"adv":{"advNo":"${it.first}","price":"${it.second}"}}"""
        }}]}"""

    private fun detail(btcLimit: String?): String =
        """{"code":"000000","data":{"adv":{"buyerBtcPositionLimit":${btcLimit?.let { "\"$it\"" }}}}}"""

    @Test
    fun `ads requiring 1 BTC or more are filtered out`() {
        val f = fetcher(
            search("a" to "4100", "b" to "4200", "c" to "4300"),
            mapOf("a" to detail("1.00000000"), "b" to detail("2"), "c" to detail("0.5"))
        )

        assertEquals(listOf(4300.0), f.fetchTopPrices(P2pSide.BUY).map { it.price })
    }

    @Test
    fun `ads without a BTC position limit are kept`() {
        val f = fetcher(search("a" to "4100"), mapOf("a" to detail(null)))

        assertEquals(listOf(4100.0), f.fetchTopPrices(P2pSide.BUY).map { it.price })
    }

    @Test
    fun `ads whose detail cannot be loaded are kept`() {
        val f = fetcher(search("a" to "4100"), mapOf("a" to null))

        assertEquals(listOf(4100.0), f.fetchTopPrices(P2pSide.BUY).map { it.price })
    }

    @Test
    fun `filtered ads are replaced by the next ranked ones up to the row count`() {
        val f = fetcher(
            search("a" to "4100", "b" to "4200", "c" to "4300", "d" to "4400"),
            mapOf("a" to detail("1"), "b" to detail(null), "c" to detail("1"), "d" to detail(null)),
            rows = 2
        )

        assertEquals(listOf(4200.0, 4400.0), f.fetchTopPrices(P2pSide.BUY).map { it.price })
    }

    @Test
    fun `details are only fetched until enough ads are kept`() {
        val f = fetcher(
            search("a" to "4100", "b" to "4200", "c" to "4300"),
            mapOf("a" to detail(null), "b" to detail(null), "c" to detail(null)),
            rows = 1
        )

        f.fetchTopPrices(P2pSide.BUY)

        assertEquals(1, requestedUrls.count { it != BinanceP2pApi.URL })
    }

    /** [count] ads numbered 1..count, best first, with prices 4001, 4002, ... */
    private fun ranked(count: Int) = search(*(1..count).map { "ad$it" to "${4000 + it}" }.toTypedArray())

    @Test
    fun `only 10 ads are requested when one of them is kept`() {
        val details = (1..10).associate { "ad$it" to detail(if (it == 1) null else "1") }
        val f = fetcher({ rows -> ranked(rows) }, details, rows = 3)

        assertEquals(listOf(4001.0), f.fetchTopPrices(P2pSide.BUY).map { it.price })
        assertEquals(listOf(10), searchedRows)
    }

    @Test
    fun `20 ads are requested when all of the first 10 are filtered out`() {
        val details = (1..20).associate { "ad$it" to detail(if (it == 12) null else "1") }
        val f = fetcher({ rows -> ranked(rows) }, details, rows = 3)

        assertEquals(listOf(4012.0), f.fetchTopPrices(P2pSide.BUY).map { it.price })
        assertEquals(listOf(10, 20), searchedRows)
    }

    @Test
    fun `details of the first 10 ads are not fetched again after requesting 20`() {
        val details = (1..20).associate { "ad$it" to detail(if (it == 12) null else "1") }
        val f = fetcher({ rows -> ranked(rows) }, details, rows = 1)

        f.fetchTopPrices(P2pSide.BUY)

        assertEquals(10 + 2, requestedUrls.count { it != BinanceP2pApi.URL })
    }

    @Test
    fun `20 ads are not requested when fewer than 10 exist`() {
        val f = fetcher({ rows -> ranked(minOf(rows, 4)) }, (1..4).associate { "ad$it" to detail("1") })

        assertEquals(emptyList<P2pAd>(), f.fetchTopPrices(P2pSide.BUY))
        assertEquals(listOf(10), searchedRows)
    }
}
