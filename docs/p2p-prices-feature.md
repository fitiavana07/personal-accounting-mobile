# Binance P2P prices (home)

Block under the home shortcuts row: top 3 **Buy** ad prices (left) and top 3 **Sell** ad prices (right) for
USDT/MGA on Binance P2P.

## Flow

`HomeFragment` → `HomeViewModel.refreshP2pPrices()` → `P2pPriceRepository.fetch()` → `HttpP2pPriceFetcher`
(`POST https://p2p.binance.com/bapi/c2c/v2/friendly/c2c/adv/search`, request/response handled by `BinanceP2pApi`)
→ `p2pPrices` LiveData → `HomeP2pPricesAdapter`.

- Buy = `tradeType: BUY` (ads you buy USDT from, cheapest first); Sell = `tradeType: SELL` (ads you sell USDT to,
  best price first). Ranking is Binance's; we keep its order.
- Both sides are fetched in parallel; a failing side is `null` and shows "–" while the other still renders.
- Fetched on every home refresh (pull-to-refresh and screen load), on its own thread so it never delays exchange rates.
- Prices are not persisted. Fiat/asset/row count are `HttpP2pPriceFetcher` constructor defaults (`MGA`, `USDT`, 3).
- The endpoint is unofficial; if Binance changes it, the block shows "–".

## BTC position filter

Ads whose `buyerBtcPositionLimit` is 1 or more (counterparty must hold that much BTC) are hidden. The search
response never carries that field, so `HttpP2pPriceFetcher` requests 10 candidates, then fetches each one's detail
(`GET .../public/c2c/adv/selected-adv/{advNo}`), best first, until 3 ads are kept (so usually only a few detail
calls). Only if all 10 are filtered out does it search again for 20 and check ranks 11–20 (the first 10 are not
fetched again). So fewer than 3 ads can be shown when only some of the 10 pass. An ad whose detail call fails or
has no limit is kept. This applies to every user of the fetcher (home
block and Binance P2P monitors).

## Ad line

One line per ad: price (bold), advertiser name, then `min–max` (compact MGA limits) at the end of the line. The
advertiser name is cut to 8 characters + `.` and takes the remaining width (not ellipsized by the view); the limits
are never truncated. The max is `dynamicMaxSingleTransAmount`
(configured max capped by the ad's remaining stock — what Binance's app shows), falling back to
`maxSingleTransAmount`.

## Payment method filter

- The header's "All methods ▾" label opens a single-choice dialog ("All methods" + the methods Binance offers).
  One filter applies to both columns; it is sent as `payTypes: [identifier]`, so Binance filters before ranking.
- Methods come from `POST .../public/c2c/adv/filter-conditions` (`{"fiat":"MGA"}`) — never hardcoded. They are cached
  in SharedPreferences (`p2p_prices`) along with the selected identifier (`P2pFilterStore`), and fetched only when
  the cache is empty.
- If a filtered fetch returns no ads on **both** sides, the identifier may have been retired: the method list is
  refreshed and cached; if the selection is no longer in it, the filter is cleared and prices are refetched
  unfiltered. If it is still listed (or the refresh fails) the selection is kept and the block shows "–".
- If the method list can't be loaded (offline, nothing cached), the dialog is replaced by a toast.
