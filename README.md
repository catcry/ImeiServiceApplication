# IMEI Whitelist Receiving Service

Version **1.5.0** · Spring Boot 3.3.5 · Java 21

A REST service that receives IMEI whitelist batches from client systems, validates them, and
writes each valid IMEI list to a CSV file. The interface is described in the Interface Control
Document (ICD) version 1.5. Its LaTeX source is in
[ImeiListServiceApplication/315_RTD_IMEI_RECEIVER_ICD_v1.3/](ImeiListServiceApplication/315_RTD_IMEI_RECEIVER_ICD_v1.3/)
(section files `latex-bonyan/01`–`09*.tex`).

- [How it works](#how-it-works)
- [Endpoints and ports](#endpoints-and-ports)
- [Login](#login)
- [Sending a batch](#sending-a-batch)
- [Validation](#validation)
- [Responses](#responses)
- [Stored files](#stored-files)
- [Logs](#logs)
- [Configuration](#configuration)
- [Build and run](#build-and-run)
- [Deployment behind nginx](#deployment-behind-nginx)
- [Changes since the last commit (1.1.0 → 1.5.0)](#changes-since-the-last-commit-110--150)
- [Known limitations and open items](#known-limitations-and-open-items)

## How it works

```
client ──HTTPS──> nginx :12444 ──HTTP──> app :12081  POST /api/v1/auth/token   → access token
client ──HTTPS──> nginx :12443 ──HTTP──> app :12080  POST /api/v1/imei/receive → validate → CSV
```

1. The client logs in once with its username and password and receives an access token.
2. It sends each batch with that token. The service checks the rate limit, the token, the
   request header, and the payload.
3. If the payload is valid, the IMEI list is written to a CSV file in `imei.storage.path`.
4. Every call is written to the audit log; the full request is also written to the request log,
   depending on its level.

TLS is handled by nginx; the application itself speaks plain HTTP.

## Endpoints and ports

| Endpoint | App port (HTTP) | nginx port (HTTPS) | Method |
|---|---|---|---|
| `/api/v1/auth/token` | `imei.auth.port` = 12081 | 12444 | POST |
| `/api/v1/imei/receive` | `server.port` = 12080 | 12443 | POST |

Each endpoint answers only on its own port; calling it on the other port returns `404`. If both
properties are set to the same port, everything is served on that one port.

## Login

```bash
curl -X POST https://10.19.129.20:12444/api/v1/auth/token -H "username: <user>" -H "password: <password>"
```

The credentials go in HTTP headers; there is no body.

| Result | HTTP | Body |
|---|---|---|
| Success | 200 | `{"accessToken":"<token>","tokenType":"Bearer","expiresIn":3600}` (with `Cache-Control: no-store`) |
| Wrong or missing credentials | 401 | `{"result":{"statusCode":401,"status":"UNAUTHORIZED","message":"Invalid or missing credentials."}}` |
| Too many logins | 429 | `{"result":{"statusCode":429,"status":"RATE_LIMITED","message":"...","retryAfterSeconds":N}}` and a `Retry-After` header |

Tokens are random, kept in memory only, and expire after `imei.auth.token-ttl-seconds`. A restart
invalidates all tokens. The client reuses its token until it expires, then logs in again.

## Sending a batch

The token is sent as `Authorization: Bearer <token>` (preferred) or as `header.token` in the
body. If both are present, the `Authorization` header is used.

```json
{
  "request": [
    {
      "controlHeader": { "conversationId": "EV-1796914105630-2YQKFBV9-L4191LRLV59WV" },
      "header": {
        "eventType": "IMEI_WHITELIST",
        "eventSource": "CAMPAIGN",
        "timeStamp": 1760000000000,
        "msisdn": 0
      },
      "payload": [
        { "a": "operation",        "v": "ADD" },
        { "a": "batchId",          "v": "BATCH-1" },
        { "a": "effectiveDate",    "v": "2026-11-21T13:05:10+03:30" },
        { "a": "qty",              "v": "3" },
        { "a": "imeiListChecksum", "v": "<sha256>" },
        { "a": "imei_list",        "v": "[\"86012345678901\",\"860123456789012\",\"8601234567890123\"]" }
      ]
    }
  ]
}
```

### Header fields

| Field | Required | Rule |
|---|---|---|
| `controlHeader.conversationId` | yes | A UUID (`3f2a1b9c-7d4e-4a10-9b2f-6c8e1d5a7b3c`) or an event ID `EV-<13-digit epoch ms>-<part>-<part>` (each part 1–32 letters or digits) |
| `header.eventType` | yes | One of `imei.header.allowed-event-types` |
| `header.eventSource` | yes | Not empty |
| `header.timeStamp` | yes | A number (epoch ms) |
| `header.msisdn` | no | Not used and not checked; any value, or none, is accepted |
| `header.token` | no | Used only when there is no `Authorization` header |

Other fields, such as `controlHeader.createTime`, are ignored.

### Payload fields

| Field (`a`) | Required | Rule |
|---|---|---|
| `operation` | no | `ADD` or `DELETE` (uppercase). Missing or empty means `ADD`. `DELETE` returns 501. |
| `batchId` | yes | Any non-empty text |
| `effectiveDate` | yes | Any non-empty text (the format is not checked) |
| `qty` | yes | Positive integer, equal to the number of IMEIs |
| `imeiListChecksum` | yes | SHA-256 of the IMEIs joined with commas, lowercase hex |
| `imei_list` | yes | JSON array of strings, sent as a string; not empty; each IMEI 14 to 16 digits |

Checksum example:

```bash
printf '%s' "86012345678901,860123456789012,8601234567890123" | sha256sum
```

Payload field names are case-sensitive (`batchId`, not `batchID`).

## Validation

Checks run in this order:

1. **Rate limit** per client IP (before anything else; the body is not checked).
2. **Token** present, valid, and not expired.
3. **controlHeader and header** (conversationId, eventType, eventSource, timeStamp).
   A failure here is remembered, but processing continues.
4. **Payload**, stopping at the first failure:
   operation → DELETE → batchId and effectiveDate → imei_list → batch size → qty → checksum.

If the payload is valid, the IMEI list is stored **even when step 3 failed**. The response then
still reports `MISSING_REQUEST`, and the log records that the list was stored.

## Responses

Every response of `/api/v1/imei/receive` has two string fields:

```json
{ "responseCode": "0", "responseDesc": "200 - EV-1796914105630-2YQKFBV9-L4191LRLV59WV - SUCCESS" }
```

- `responseCode` is `"0"` when the event was received, whatever the result. Only `401` (token)
  and `429` (rate limit) return their code instead, because the event is refused before it is read.
- **The HTTP status is `200` for every received event** (`responseCode` `"0"`), including
  rejected batches and server errors. It is an acknowledgement for the event producer, which does
  not act on the result. For `401` and `429` the HTTP status is the same as `responseCode`.
- `responseDesc` is `<result code> - <conversationId> - <status>` and reports the real result,
  e.g. `400 - EV-... - CHECKSUM_MISMATCH`. If the conversationId is missing or invalid, a `-` is
  written in its place.
- Only `SUCCESS` means the batch was stored and the request was fully valid.

```
HTTP 200
{"responseCode":"0","responseDesc":"400 - EV-1796914105630-2YQKFBV9-L4191LRLV59WV - CHECKSUM_MISMATCH"}
```

| Status | Result code (in responseDesc) | HTTP status | responseCode | IMEI list stored |
|---|---|---|---|---|
| `SUCCESS` | 200 | 200 | `"0"` | yes |
| `MISSING_REQUEST` (invalid controlHeader/header, payload valid) | 400 | 200 | `"0"` | **yes** |
| `MISSING_REQUEST` (invalid header and invalid payload; body missing or unreadable; no `request`; `batchId`/`effectiveDate` missing) | 400 | 200 | `"0"` | no |
| `INVALID_OPERATION` | 400 | 200 | `"0"` | no |
| `INVALID_IMEI_LIST` | 400 | 200 | `"0"` | no |
| `QTY_INVALID` / `QTY_MISMATCH` | 400 | 200 | `"0"` | no |
| `CHECKSUM_MISMATCH` | 400 | 200 | `"0"` | no |
| `BATCH_SIZE_EXCEEDED` | 413 | 200 | `"0"` | no |
| `INTERNAL_SERVER_ERROR` | 500 | 200 | `"0"` | no |
| `NOT_IMPLEMENTED` (DELETE) | 501 | 200 | `"0"` | no |
| `TOKEN_INVALID` | 401 | **401** | `"401"` | no |
| `RATE_LIMITED` (with `Retry-After` header) | 429 | **429** | `"429"` | no |

`DUPLICATE_IGNORED`, `IDEMPOTENCY_MISMATCH` and `QUOTA_EXCEEDED` are defined but not returned yet.

## Stored files

Each valid batch is written to `imei.storage.path` as:

```
<operation>_<batchId>_<yyyyDDD>_<HHmmss>.csv      e.g. ADD_BATCH-1_2026355_134512.csv
```

- One IMEI per line, in the order received.
- Only the **first 14 digits** of each IMEI are stored (the check digit or software version is
  dropped). The checksum is still checked on the IMEIs exactly as sent.
- Characters in `batchId` other than letters, digits and `-` become `_`.
- The file is written to a `.tmp` file first and then renamed, so a reader never sees a partial file.

## Logs

| Log | Default file | Content | Rotation | Kept |
|---|---|---|---|---|
| Application | `/home/catcry/data/imei-service.log` | Start-up, errors, one `Rejected:` line per rejected call with the exact reason | daily and at 100 MB | 90 days |
| Audit | `/home/catcry/data/audit/imei-audit.log` | One row for **every** call: IP, port, user, conversationId, batchId, HTTP status, `result` (the real status, e.g. `CHECKSUM_MISMATCH`), time, response | daily | 90 days |
| Request | `/home/catcry/data/audit/imei-request.log` | Full request body, `result`, `stored` and the response, filtered by level | daily | 30 days |

Received events always have HTTP status 200, so use the `result` field, not `status`, to find
rejected calls. Request log levels (`imei.request.log.level`) are also based on the result:

| Level | Calls written |
|---|---|
| `INFO` | every call (including logins, invalid tokens and rate-limited calls) |
| `WARN` | rejected calls whose list was still stored, plus everything in `ERROR` |
| `ERROR` (default) | rejected calls where nothing was stored, and server errors |

All logs append on restart and are never overwritten. Old files are deleted at rollover and at
start-up. Tokens and passwords are never written to any log: `accessToken` and `header.token` are
shown as `***`. At `INFO`, the request log contains full IMEI lists, so use it only while
investigating.

To find why a call was rejected, search the application log for its conversationId:

```bash
grep "<conversationId>" /home/catcry/data/imei-service.log
```

## Configuration

All settings are in
[application.properties](ImeiListServiceApplication/src/main/resources/application.properties).
Any of them can be overridden without rebuilding, with an `application.properties` file next to
the jar or a command-line option such as `--imei.request.log.level=INFO`.

| Property | Default | Meaning |
|---|---|---|
| `server.port` | 12080 | Port of `/api/v1/imei/**` |
| `imei.auth.port` | 12081 | Port of `/api/v1/auth/**` |
| `server.address` | (all) | Set to `127.0.0.1` to accept connections only from nginx on the same host |
| `server.forward-headers-strategy` | native | Read the client IP from `X-Forwarded-For` (trusted only from private/loopback addresses) |
| `imei.auth.username` / `imei.auth.password` | | Client credentials |
| `imei.auth.token-ttl-seconds` | 3600 | Token lifetime |
| `imei.batch.max-size` | 1000 | Maximum IMEIs per batch |
| `imei.header.allowed-event-types` | `IMEI_WHITELIST,IMEI_WHITELIST_FOR_FIRST_USAGE` | Accepted `eventType` values, comma-separated |
| `imei.storage.path` | `/home/catcry/data` | Folder for the CSV files |
| `imei.ratelimit.min-interval-ms` | 10000 | `/imei/receive`: 1 request per 10 s per IP |
| `imei.ratelimit.token.min-interval-ms` | 300000 | `/auth/token`: 1 request per 5 min per IP |
| `logging.file.name` | `/home/catcry/data/imei-service.log` | Application log |
| `logging.logback.rollingpolicy.max-file-size` / `max-history` | 100MB / 90 | Application log rotation |
| `imei.audit.log.file` / `imei.audit.log.max-history` | `.../audit/imei-audit.log` / 90 | Audit log |
| `imei.request.log.level` | ERROR | Request log level |
| `imei.request.log.file` / `imei.request.log.max-history` | `.../audit/imei-request.log` / 30 | Request log |

## Build and run

```bash
cd ImeiListServiceApplication && mvn clean package
```

```bash
java -jar ImeiListServiceApplication/target/ImeiListServiceApplication-1.5.0.jar
```

## Deployment behind nginx

The nginx configuration is in [deploy/nginx/imei-service.conf](deploy/nginx/imei-service.conf):

- `https://10.19.129.20:12443/api/v1/imei/receive` → `127.0.0.1:12080`
- `https://10.19.129.20:12444/api/v1/auth/token` → `127.0.0.1:12081`
- TLS 1.2/1.3 only; other paths return 404 and methods other than POST return 403.
- nginx replaces `X-Forwarded-For` with the real client address, so clients cannot change the IP
  used by the rate limit.

Before deploying:

1. Put a certificate whose subjectAltName contains `IP:10.19.129.20` at
   `/etc/nginx/ssl/imei-service.crt` and `.key`.
2. Copy the configuration to `/etc/nginx/conf.d/`, then run `sudo nginx -t && sudo systemctl reload nginx`.
3. Set `server.address=127.0.0.1` so clients cannot reach the app directly on 12080/12081.
4. Open only 12443 and 12444 in the firewall.

## Changes since the last commit (1.1.0 → 1.5.0)

The last commit is `57514c4` "OAuth Enabled" (2026-12-04). Changes since then:

### 1.5.0: HTTP 200 acknowledgement

- **HTTP status 200 for every received event** (`responseCode` `"0"`), including rejected
  batches and server errors, as an acknowledgement for the event producer. Before, the HTTP status
  was the result code (400, 413, 500, 501). Only 401 and 429 keep their HTTP status.
- **responseDesc** carries the result code and status, e.g. `400 - EV-... - CHECKSUM_MISMATCH`.
- **New `result` field** in the audit and request logs with the real status; the request log
  level is now based on it (`ResponseStatus`, `ImeiResponseFactory`, `ApiAuditFilter`,
  `RateLimitFilter`).
- Project version 1.5.0 in `pom.xml`; ICD version 1.5.

### 1.4.0

#### Interface (ICD v1.3 and 1.4)

- **New response format** for `/imei/receive`: `{"responseCode","responseDesc"}` replaces the
  old `response[].result` envelope (`ImeiResponse`, new `ResponseStatus`, `ImeiResponseFactory`).
- **responseCode** is `"0"` for every received event, including 500 and 501; only 401 and 429
  return their code.
- **Login fix:** the login compared the configured credentials with themselves, so any
  username and password was accepted. It now compares them with the headers sent.
- **Login 401** now returns the `result` body from the ICD.
- **Validation order** follows the ICD; `DELETE` is now rejected right after the operation check.
- **Header checks:** `conversationId` must be a UUID or an `EV-...` event ID; `eventType` must be
  one of the allowed values; `eventSource` and `timeStamp` are required.
- **msisdn** is no longer checked or mapped; any value is accepted.
- **operation** is optional; missing or empty means `ADD`.
- **Invalid header, valid payload:** the IMEI list is now stored, and the response still reports
  `MISSING_REQUEST`.
- **IMEIs** may be 14 to 16 digits; only the first 14 are stored.
- **Stricter payload checks:** `qty` must be positive, the IMEI list must not be empty, a missing
  `batchId` returns `MISSING_REQUEST` instead of a server error, and the checksum must be lowercase.
- **Unreadable JSON or wrong content type** returns `MISSING_REQUEST` (new
  `ImeiExceptionHandler`).
- **Rate limit:** the 429 body follows the ICD, `Retry-After` is the actual remaining time
  rounded up, and the login endpoint has its own limit (1 per 5 minutes).

#### Deployment

- **Separate ports** for login and the service (`PortConfig`, `PortRoutingFilter`).
- **Running behind nginx:** the client IP is taken from `X-Forwarded-For`, and an nginx
  configuration is included (`deploy/nginx/imei-service.conf`).

#### Logging

- **Audit log** moved to its own file, covers both endpoints, masks tokens, and keeps each entry
  on one row (`ApiAuditFilter`, new `logback-spring.xml`).
- **New request log** with the full request body, filtered by `imei.request.log.level`
  (`CachedBodyRequest`).
- **Application log** now rotates daily and at 100 MB, and keeps 90 days.

#### Clean-up

- Removed the unused `AuthenticationService` and `CsvExportService`.
- Project version raised to 1.4.0 in `pom.xml`.
- ICD updated to version 1.4 (`315_RTD_IMEI_RECEIVER_ICD_v1.3/latex-bonyan/`).


## Known limitations and open items

- **Checksum rule differs from the current client.** The client sends the SHA-256 of the raw
  `imei_list` text (for example `["86127607337521"]`), while the service expects the IMEIs joined
  with commas, so these batches fail with `CHECKSUM_MISMATCH`.
- **Only the first element of `request` is processed.** Some clients send several events in one
  request; the others are ignored without an error.
- **eventType spelling:** the client sends `IMEI_WHITE_LIST_FOR_FIRST_USAGE`, which is not in the
  default allowed list.
- **No duplicate detection yet.** A resent batch is stored again.
- **File name collision:** two batches with the same `batchId` stored in the same second write to
  the same file name; the second one replaces the first.
- **DELETE** is not implemented.
- **Tokens are in memory**, so a restart logs all clients out.
- **No automated tests.**
