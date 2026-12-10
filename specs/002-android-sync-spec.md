# Spec: synchronising the Android app with business-app

business-app is a server holding one **business entity** per API token. The
Android app synchronises its **instruments** and **accounts** with it.
Transactions, templates, alerts and the rest are out of scope for now.

**No field is added to the Android `Account` or `Instrument`.** business-app
has the Android fields (instrument, intermediary instrument, liquidity level,
APR, income on intermediary, linked revenue account). The only extra on the
server is an account *description*, which is not on the wire.

## What the user does

A new screen, **Sync with business-app**, with:

- **API URL**: the base URL shown in business-app's *Settings*, for example
  `https://biz.example.com` (no path, no trailing slash needed).
- **API token**: copied from business-app's *Settings*; it looks like `bza_`
  followed by 43 characters.
- A **Sync now** button, and the result of the last attempt.

The URL and the token are stored like `SyncSettingsStore` stores its settings,
and are excluded from backups. The token is a secret: never log it, never show
it after it is entered (show its first 8 characters).

## Protocol

One route: `POST {apiUrl}/api/sync/v1`, JSON in and out (UTF-8), with the
header `Authorization: Bearer <token>`. The server knows the business entity
from the token: the app never sends one.

### Request

```json
{
  "deviceId": "3f9a...",
  "since": 41,
  "instruments": [
    {
      "stamp": {
        "time": 1767225600123,
        "device": "3f9a..."
      },
      "deleted": false,
      "code": "USD",
      "note": "US Dollar",
      "type": "currency",
      "decimalPlaces": 2
    },
    {
      "stamp": {
        "time": 1767225700000,
        "device": "3f9a..."
      },
      "deleted": true,
      "code": "GLD"
    }
  ],
  "accounts": [
    {
      "stamp": {
        "time": 1767225600456,
        "device": "3f9a..."
      },
      "id": "7b0c5d52-1f0e-4f55-9a53-3f0c7a2d9e11",
      "name": "Savings",
      "type": "asset",
      "instrumentCode": "BTC",
      "intermediaryInstrumentCode": "USD",
      "liquidityLevel": "crypto",
      "aprPercent": 4.5,
      "incomeOnIntermediary": true,
      "linkedRevenueAccountId": "0f0e6c1e-6d3b-4c43-8a5e-2b7d3c9f1a22"
    }
  ]
}
```

- `deviceId`: the app's device id (the one of its stamps). It must **not** be
  `server`, which is the device the server stamps its own changes with.
- `since`: the **cursor** the server gave in its last answer (`0` the first
  time).
- `instruments`, `accounts`: the records to send, both optional. A record has
  its **stamp** (the same
  `Stamp(time, deviceId)` as `sync_meta`: `time` in ms, `device` the device id)
  and its fields, in the shape of the backup rows (`BackupRowJson.kt`):
  `instrumentCode` and `intermediaryInstrumentCode` hold instrument **codes**.
  Absent optional fields mean null; `incomeOnIntermediary` and `deleted` may be
  left out when false.
- A **deleted** record (a tombstone) carries only its key, the `stamp` and
  `"deleted": true`: `code` for an instrument, `id` for an account.
- Values are the app's: instrument `type` is `currency`, `cryptocurrency` or
  `stock`; account `type` is one of
  `AccountTypes` (`asset`, `liability`, `equity`, `revenue`, `expense`,
  `drawing`, `gain`, `loss`); `liquidityLevel` is one of `LiquidityLevels`
  (`cash_and_equivalents`, `accounts_receivable`, `stocks`, `crypto`,
  `other_long_term_assets`). Account ids are UUIDs (any case). `aprPercent` is
  a JSON number, 0 or more.
- At most about 500 records per answer come back; send as many records as
  needed, there is no hard limit.

### Response

```json
{
  "cursor": 57,
  "hasMore": false,
  "instruments": [
    {
      "stamp": {
        "time": 1767225800000,
        "device": "server"
      },
      "deleted": false,
      "code": "EUR",
      "note": "",
      "type": "currency",
      "decimalPlaces": 2
    }
  ],
  "accounts": [
    {
      "stamp": {
        "time": 1767225800001,
        "device": "server"
      },
      "deleted": true,
      "id": "5a1d..."
    }
  ],
  "rejected": [
    {
      "kind": "account",
      "id": "7b0c...",
      "reason": "DUPLICATE_NAME",
      "message": "An account named 'Savings' already exists"
    }
  ]
}
```

- `instruments`, `accounts`: what changed on the server after `since`, in the
  same record shape (tombstones included), **leaving out** the records this
  request just sent and the server took.
- `cursor`: store it, and send it as `since` next time. If `hasMore` is true,
  there is more: send another request right away with `since` = this cursor
  (and no records), until `hasMore` is false.
- `rejected`: the records of the request the server did not take (below).

### Statuses

| Status              | Meaning                                                                                                    |
|---------------------|------------------------------------------------------------------------------------------------------------|
| 200                 | Done. Look at `rejected`.                                                                                  |
| 400                 | The request is malformed (for example no stamp, or a negative `since`). A bug of the app: do not retry.    |
| 401                 | The token is wrong, **disabled or regenerated** in business-app. Stop, tell the user to enter a new token. |
| 5xx / network error | Try again later; nothing was lost, repeating a request is safe.                                            |

## Merging: reuse what the app has

Same rules as the peer-to-peer sync, with the server as one more peer:

- **Last write wins per record**: the higher stamp (by `time`, then by`device`)
  wins. A tombstone competes like any edit. Use`SyncMerge.merge(local, remote)`
  on the `meta` of the records of the response; the records of
  `takenFromRemote` are written locally (upsert, or delete for a tombstone),
  and their meta stored in `sync_meta`.
- A record is identified by `RecordKey(kind, id)`: kind `INSTRUMENT` with the
  **code**, kind `ACCOUNT` with the account **id** (what `sync_meta` already
  uses).
- Call `StampClock.observe(stamp)` for every stamp received, so that the next
  local write is after them.
- Write what was received and store the new cursor **in one database
  transaction**: if applying fails, keep the old cursor. Apply instruments
  before accounts (an account refers to an instrument), and check the result
  with
  `SyncRules.violation`, as the peer sync does.
- Instrument **codes never change**; the code is the identity. Editing the code
  in the app is, for the server, a deletion of the old instrument and the
  creation of a new one (the app's own rule, if any, applies unchanged).

## What to send

The server ignores a record whose stamp is not newer than its own, so **sending
too much is harmless**, but sending too little loses changes. Keep, per record,
the stamp the server last **acknowledged** (a small table
`server_sync_meta(kind, id, stampTime, stampDevice)`), and send every record,
live or tombstone, whose stamp in
`sync_meta` differs from it. The first synchronisation therefore sends
everything. After a successful request, acknowledge the stamps of the records
sent and not rejected, and also those received from the server.

Why not "everything newer than the last sync": the peer-to-peer sync can bring
in records with older stamps.

## Handling `rejected`

| `reason`             | What it means                                                                                               | What the app does                                                                                                                                   |
|----------------------|-------------------------------------------------------------------------------------------------------------|-----------------------------------------------------------------------------------------------------------------------------------------------------|
| `DUPLICATE_NAME`     | Another account of the business entity has the name (ignoring case). The server did not take the record.    | Keep the account, do not acknowledge it, and ask the user to rename it. Renaming gives it a new stamp, so it is sent again. Do not retry unchanged. |
| `IN_USE`             | A deletion was refused: the account is used by transactions on the server, or the instrument by an account. | Nothing to do: the same response holds the record again, with a newer stamp, so the merge restores it.                                              |
| `UNKNOWN_INSTRUMENT` | The account refers to an instrument code the business entity does not have.                                 | Instruments are sent in the same request, so this means the instrument was refused or deleted: show it, and retry after the instrument is fixed.    |
| `INVALID`            | The record is malformed (unknown type, blank name, decimal places out of 0 to 18, ...).                     | Show `message`; do not retry until the record is edited.                                                                                            |

A rejected record does not stop the others: the rest of the request is applied.

## Constraints of the Android app

- API 19 and OkHttp 3.12: TLS 1.2 has to be enabled explicitly on API 19
  (`SSLSocketFactory` wrapper that enables
  `TLSv1.2`), and the server is expected to be reached over HTTPS. Plain HTTP
  only for a local network, after a warning.
- JSON with `org.json`, as the rest of the app (`SyncJson`, `BackupRowJson`).
  Build the request with the existing
  `toJson()` functions plus the `stamp`; do not use `JSONObject.NULL` for
  absent optional fields, leave them out.
- Do not run the synchronisation on the main thread. One synchronisation at a
  time.
- Follow the repo rules: layering checked by `ArchitectureTest` (the HTTP
  client and the mapping belong to
  `features/sync`), tests first, and no `Co-Authored-By` trailer in this repo's
  commits.

## Tests the app should have

- Mapping: an `Account` and an `Instrument` to and from the wire JSON,
  including the optional fields left out, a tombstone, and each type and
  liquidity level.
- Request building: a record is sent when its stamp differs from the
  acknowledged one, not when it is the same, and everything is sent the first
  time.
- Response handling with a fake server: a newer remote record is written
  locally; an older one is not; a tombstone deletes; the cursor is stored only
  when applying succeeded; `hasMore` makes another request.
- `rejected`: `DUPLICATE_NAME` is surfaced and not acknowledged; `IN_USE`
  restores the record; 401 stops and asks for a new token.
- A scripted end to end run against business-app is possible: it exposes the
  same routes in development (`./mvnw spring-boot:run`), and
  `backend/src/test/java/dev/fitiavana/bizapp/api/sync/SyncApiIntegrationTest.java`
  shows the expected exchanges.
