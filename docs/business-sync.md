# Sync with business-app

Keeps the **instruments** and **accounts** in step with a business-app server (one business entity per API
token). Transactions, templates, alerts and the rest are not part of it. Spec: `specs/002-android-sync-spec.md`.
The server is one more peer of the P2P merge (see `p2p-sync.md`): same stamps, same last-write-wins, same repair.
No field was added to `Account` or `Instrument`.

## Screen

Overflow menu → **Sync with business-app** (`ui/sync/BusinessSyncActivity`, `BusinessSyncViewModel`):
API URL, API token, **Sync now**, and the last result with the records the server rejected.

- The URL is `scheme://host[:port]` (no path); a trailing slash is dropped. `http://` is accepted for a local
  network: a warning dialog must be accepted before it is saved, and the screen then says the exchange is not
  encrypted. Cleartext needs `android:usesCleartextTraffic="true"` in the manifest (targetSdk 36 blocks it).
- The token is `bza_` + 43 characters. It is **sealed** with `features/crypto/SecretCipher` (AndroidKeyStore
  AES-GCM, key alias `business_sync_token`), never logged, and only its first 8 characters are shown once saved.
  The URL, sealed token, cursor and last result live in the `business_sync` preferences, which are excluded from
  auto backup, cloud backup and device transfer.
- **Android 6.0+ only**, as for Cloud Backup: the keystore has AES from API 23 and an unsealed token is never
  stored. Below that the screen says it is unavailable. (The spec targets API 19; this is a deliberate deviation.)

## Protocol

`POST {apiUrl}/api/sync/v1`, JSON, `Authorization: Bearer <token>`. `BusinessSyncJson` builds the request and
reads the response (rows via `BackupRowJson`, plus `stamp {time, device}`; absent optionals are left out, a
tombstone carries only its key, the stamp and `deleted: true`). `coingeckoId` and `stockApiSymbol` stay on the
device. `OkHttpBusinessSyncApi` runs it over the shared OkHttp client (`AppContainer`).

| Answer | Result |
|---|---|
| 200 | applied; `rejected` is listed |
| 400 | `BAD_REQUEST`, not retried |
| 401 | `TOKEN_REJECTED`: enter a new token |
| 5xx / network / not JSON | `UNAVAILABLE`, nothing changed, safe to repeat |

## What is sent

`server_sync_meta(kind, id, stampTime, stampDevice)` holds the stamp the server last acknowledged. Every
instrument/account (live or tombstone) whose `sync_meta` stamp differs is sent, so the first run sends everything.
A record from before sync existed (no stamp) is stamped first. After a successful request the stamps of the
records sent and not rejected are acknowledged, and so are the stamps of every record received (when a local edit
was newer, the stamps differ, so it is sent back).

## What is applied

`BusinessSyncRepository` → `SyncRepository.applyRecords`: `SyncMerge.merge` on the response meta, the clock
observes every stamp, `SyncRepair` and `SyncRules` run, instruments are written before accounts, balances are
recalculated, and the acknowledgements are written **in the same transaction**. The cursor is stored after the
commit, so a failed apply keeps the old one. `hasMore` sends another request at once with `since` = the cursor
and no records; a cursor that does not advance while `hasMore` is true stops with `APPLY_FAILED`. Server values
that are unknown (instrument type, account type, liquidity level, negative APR) fail the whole page.
Writes go to `sync_meta` directly, not through `ChangeTracker.touch`, so applying the server's changes does not
trigger P2P auto-sync. One synchronisation runs at a time (`sync()` returns null while another runs); the screen
runs it on `Dispatchers.IO`.

## Rejected records

| `reason` | App behaviour |
|---|---|
| `DUPLICATE_NAME` | kept, not acknowledged; the screen asks to rename it (a new stamp sends it again) |
| `IN_USE` | nothing: the same answer holds the record again with a newer stamp, so the merge restores it |
| `UNKNOWN_INSTRUMENT` | shown; sent again on the next sync |
| `INVALID` | shown with the server's message |

A rejected record is not acknowledged, so it is sent again on every sync until edited; the server rejects it
again (harmless). The rest of the request is applied.

## Tests

`BusinessSyncJsonTest`, `OkHttpBusinessSyncApiTest`, `BusinessSyncSettingsStoreTest`, `SyncBackupRulesTest`,
`ServerSyncMetaDaoTest`, `Migration28To29Test`, `BusinessSyncRepositoryTest` (a scripted fake server over a
`SyncDevice`), `BusinessSyncViewModelTest`, `BusinessSyncActivityTest`, `MainMenuSyncTest`, `CleartextManifestTest`.
