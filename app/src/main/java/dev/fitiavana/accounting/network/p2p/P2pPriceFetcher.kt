package dev.fitiavana.accounting.network.p2p

import dev.fitiavana.accounting.network.Api19HttpClients
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import java.io.IOException

/** Talks to Binance P2P. Synchronous — call off the main thread. */
interface P2pPriceFetcher {
    /** The best ads for one side, optionally only those accepting [payType] (a payment method identifier). */
    @Throws(IOException::class)
    fun fetchTopPrices(side: P2pSide, payType: String? = null): List<P2pAd>

    @Throws(IOException::class)
    fun fetchPaymentMethods(): List<P2pPaymentMethod>
}

class HttpP2pPriceFetcher(
    private val fiat: String = "MGA",
    private val asset: String = "USDT",
    private val rows: Int = 3,
    private val client: OkHttpClient = Api19HttpClients.build()
) : P2pPriceFetcher {

    /**
     * The best [rows] ads, skipping those only open to buyers holding [MAX_BUYER_BTC_POSITION] BTC or more. The
     * search results don't carry that condition, so each candidate's detail is fetched, best first, until [rows]
     * ads are kept. Only [FIRST_CANDIDATES] ads are searched first; just when all of them are filtered out are
     * [MORE_CANDIDATES] searched, checking only the ones not seen yet. An ad whose detail can't be loaded is kept:
     * the filter must not hide prices on a flaky call.
     */
    @Throws(IOException::class)
    override fun fetchTopPrices(side: P2pSide, payType: String?): List<P2pAd> {
        val first = search(side, payType, FIRST_CANDIDATES)
        val kept = openToSmallHolders(first)
        if (kept.isNotEmpty() || first.size < FIRST_CANDIDATES) return kept
        return openToSmallHolders(search(side, payType, MORE_CANDIDATES).drop(FIRST_CANDIDATES))
    }

    private fun search(side: P2pSide, payType: String?, candidates: Int): List<P2pAd> =
        BinanceP2pApi.parseAds(
            post(BinanceP2pApi.URL, BinanceP2pApi.requestBody(fiat, asset, side, maxOf(rows, candidates), payType))
        )

    private fun openToSmallHolders(ads: List<P2pAd>): List<P2pAd> =
        ads.asSequence().filter(::isOpenToSmallHolders).take(rows).toList()

    private fun isOpenToSmallHolders(ad: P2pAd): Boolean {
        val advNo = ad.advNo ?: return true
        val limit = try {
            BinanceP2pApi.parseBuyerBtcPositionLimit(get(BinanceP2pApi.detailUrl(advNo)))
        } catch (e: IOException) {
            null
        }
        return limit == null || limit < MAX_BUYER_BTC_POSITION
    }

    @Throws(IOException::class)
    override fun fetchPaymentMethods(): List<P2pPaymentMethod> =
        BinanceP2pApi.parsePaymentMethods(
            post(BinanceP2pApi.FILTER_CONDITIONS_URL, BinanceP2pApi.filterConditionsBody(fiat))
        )

    private fun post(url: String, json: String): String {
        val body = RequestBody.create(MediaType.parse("application/json; charset=utf-8"), json)
        return execute(Request.Builder().url(url).post(body).build())
    }

    private fun get(url: String): String = execute(Request.Builder().url(url).build())

    private fun execute(request: Request): String {
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Request failed: HTTP ${response.code()}")
            return response.body()?.string() ?: throw IOException("Empty response body")
        }
    }

    private companion object {
        /** Ads requiring the buyer to hold at least this much BTC are hidden. */
        const val MAX_BUYER_BTC_POSITION = 1.0

        /** Ads requested by the first search, to keep the number of detail calls low. */
        const val FIRST_CANDIDATES = 10

        /** Ads requested by the second search, made only when all of the first ones were filtered out. */
        const val MORE_CANDIDATES = 20
    }
}
