# GE observations v1

Each POST body is one UTF-8 JSON object. No vendor discovery, read API or response commands. For development only, HTTP is also accepted on 127.0.0.1 or IPv6 loopback. No URL credentials, query, fragment, redirects or cookies. Use Content-Type application/json and Authorization Bearer followed by a space and the receiver's key. Keys use 16–256 characters from `[A-Za-z0-9._~+/=-]`. Issue a random, revocable key with at least 128 bits of entropy per writer. The hosted preview expects 64 lowercase hex characters.

```json
{
  "schema": "ge-events/1",
  "stream": "a7719a51-9b9b-49b8-830c-b9938f1cbdb7",
  "economy": "main",
  "batch": 2,
  "observedAt": 1797000002000,
  "changes": [
    {"sequence":1,"observedAt":1797000001000,"offer":{"slot":0,"state":"BUYING","itemId":565,"total":2,"filled":1,"price":"200","spent":"199"}}
  ],
  "slots": [
    {"slot":0,"state":"BUYING","itemId":565,"total":2,"filled":1,"price":"200","spent":"199"}
  ]
}
```

## Connection codes

A receiver can offer a single copy button for `ge1 <endpoint> <write-key>` with literal spaces and no angle brackets. Use an absolute URL, percent-encode spaces, and use the key format above. Keep the code within 2,048 characters. The key is separate from the URL and travels only as a bearer credential in requests. The plugin displays the scheme, host and port for confirmation. It stores the confirmed code unencrypted in local plugin data. A code is reusable until revoked. Never publish a live code. Use one key per character. Neither the account hash nor its settings digest is included in the protocol.

## Fields and ordering

- Reject unknown schema versions. Ignore additional fields within v1. Breaking changes require a new version. Numbers except GP are nonnegative JSON integers within JavaScript's safe integer range.
- A random UUID identifies one observation stream. Login, hopping, connection loss, economy switch or reconfiguration can start a new stream. Partition by receiver link and economy before ordering. `main` includes ordinary worlds, `hc` means the HARDCORE_MAIN world flag. Membership, PvP, bounty, skill total and high risk flags are allowed. Other flags, including seasonal, Deadman, tournaments and beta, fail closed. An empty flag set represents ordinary free worlds. No account mode is inferred.
- Batch numbers start at 1 per stream. Change sequences start at 1 and increase across batches. Timestamps are wall-clock Unix milliseconds observed by the client. Packet time is flush time. Sequence controls order even when timestamps tie. A bad clock can cause rejection or stale stream selection.
- Apply up to 256 changes in order, then reconcile the snapshot. Each offer is copied on observation. Slots are unique in snapshots, zero-based 0–7. Missing means unknown. Only explicit EMPTY clears a slot. At logout or a full event buffer, a boundary flush uses the last copied slots. The first baseline ignores login resets. Changes flush after about three seconds, with a network heartbeat after about one minute when caught up. A visible slot difference also triggers a flush.
- States are EMPTY, BUYING, SELLING, BOUGHT, SOLD, CANCELLED_BUY and CANCELLED_SELL. EMPTY zeros all offer values. Otherwise itemId and total are positive signed 32-bit integers. Filled is cumulative from zero through total. BOUGHT and SOLD require total filled. Price is the listed unit price. Spent is RuneLite's cumulative getSpent value, including on sales. Both are nonnegative decimal strings through signed 64-bit maximum. Preserve them losslessly. The hosted preview has narrower limits including Number.MAX_SAFE_INTEGER for totals.
- Receivers should limit bodies to 100,000 UTF-8 bytes, reject bad shapes and untrusted keys, and store only allowlisted fields. The examples use a 24-hour lookback and two-minute future tolerance.

## Recovery and interpretation

Use one outstanding request per writer. Commit atomically before returning an empty 204 for acceptance or an already processed duplicate. Persist ordering and deduplicate by link, economy, stream and batch. Prefer durable retired-stream markers. The in-memory receiver remembers 64 retired stream IDs and ignores older baselines by observation time. Never share a key between clients. Local file locks cover the same key in the same plugin folder only. Different computers cannot detect each other. A snapshot is stale after 75 seconds in the demo.

Successful requests are spaced at least 1.1 seconds apart during catch-up within a sender session. The plugin serializes file work off the game thread, atomically replaces a bounded 64-packet outbox before sending and replays unacknowledged packets first. Delivery is best effort. A crash before flush or disk commit, power loss, storage failure, overflow, revoked key or receiver expiration can lose data. A lost acknowledgement can repeat a packet. Network errors, 408, 429 and 5xx retry after 2, 4, 8, 16, 32 then 64 seconds, subject to eligible ticks. Other responses pause, including redirects and unexpected success codes. No response body is interpreted. Do not bypass a rejected head packet silently.

The [reference reducer](protocol.cjs) handles repeated cumulative observations, explicit clears and rapid slot reuse. A matching open offer followed by a terminal books **filled** once, including a partial cancellation. Zero fills book nothing. Collection is never another trade. A matching visible completion after relog may be inferred from the snapshot and is marked. A terminal on first sight, an unexplained replacement or a regressing total is insufficient. Gaps are sticky warnings. Entire trades completed and collected while away, identical offline replacements, transient states during login and unobserved collection amounts cannot be reconstructed. RuneLite supplies no globally unique order ID here. Even a match on side, item, quantity and limit price is only evidence.

Never sum cumulative snapshots. A difference between consistent observations may describe multiple fills at different prices. Two items for 399 GP do not prove any particular pair of prices. The receiver's grossGp field preserves the reported value verbatim. No tax, net proceeds or profit is asserted. Per-item rounding, exemptions, caps and rule changes can make averages misleading. The hosted preview uses estimated tax and adjacent integer lots for mixed totals. Its trade inference can differ from the conservative demo, particularly for bare terminal events. Reconcile with your own records before relying on results.
