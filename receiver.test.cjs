const test = require("node:test");
const assert = require("node:assert/strict");
const { randomUUID } = require("node:crypto");
const { advanceFeed, parsePacket } = require("./protocol.cjs");
const receiver = require("./receiver.cjs");
const now = Date.now();
const stream = randomUUID();
const empty = { slot: 0, state: "EMPTY", itemId: 0, total: 0, filled: 0, price: "0", spent: "0" };
const open = { ...empty, state: "BUYING", itemId: 565, total: 2, price: "200" };
const partial = { ...open, filled: 1, spent: "199" };
const bought = { ...open, state: "BOUGHT", filled: 2, spent: "399" };
const selling = { ...open, state: "SELLING", price: "3000000000" };
const sold = { ...selling, state: "SOLD", filled: 2, spent: "6000000001" };
function packet(batch, slots, offers = [], seq = 0) {
  return {
    schema: "ge-events/1",
    stream,
    economy: "main",
    batch,
    observedAt: now + batch,
    changes: offers.map((offer, i) => ({ sequence: i + 1 + seq, observedAt: now, offer })),
    slots,
  };
}
const apply = (prev, p) => advanceFeed(prev, parsePacket(p, now), now);

test("multiple prices, duplicate state, immediate identical relist, sale and collection", () => {
  const cycle = [open, partial, bought, bought, empty];
  const p = packet(2, [empty], [...cycle, ...cycle, selling, sold, empty]);
  const result = apply(apply(undefined, packet(1, [empty])).feed, p);
  assert.deepEqual(
    result.trades.map((t) => t.grossGp),
    ["399", "399", "6000000001"],
  );
  assert.equal(result.feed.gap, false);
  assert.deepEqual(result.feed.slots, [empty]);
  assert.equal(apply(result.feed, p), null);
  assert.equal(apply(result.feed, packet(1, [open])), null);
  assert.deepEqual(apply(result.feed, { ...p, batch: 3 }).trades, []);
});

test("partial cancellations use cumulative fills once and full cancellations book nothing", () => {
  const changes = [
    open,
    { ...open, state: "CANCELLED_BUY" },
    empty,
    open,
    partial,
    { ...partial, state: "CANCELLED_BUY" },
    empty,
    selling,
    { ...selling, state: "CANCELLED_SELL", filled: 1, spent: "3000000000" },
    empty,
  ];
  const result = apply(undefined, packet(1, [empty], changes));
  assert.deepEqual(
    result.trades.map((t) => [t.qty, t.buy, t.grossGp]),
    [
      [1, true, "199"],
      [1, false, "3000000000"],
    ],
  );
});

test("offline baseline, recovery, old writer and missing slot", () => {
  assert.deepEqual(apply(undefined, packet(1, [bought])).trades, []);
  const first = apply(undefined, packet(1, [partial, { ...selling, slot: 7 }]));
  const resumed = apply(first.feed, { ...packet(2, [bought]), stream: randomUUID(), batch: 1 });
  assert.equal(resumed.trades[0].inferred, true);
  assert.equal(resumed.feed.slots.length, 2);
  assert.equal(apply(resumed.feed, packet(3, [empty])), null);
  assert.deepEqual(apply(resumed.feed, { ...packet(3, [bought]), stream: resumed.feed.stream, batch: 2 }).trades, []);
});

test("gaps, unexplained terminals, inconsistent values and malformed packets", () => {
  const first = apply(undefined, packet(1, [partial]));
  for (const p of [packet(3, [bought]), packet(2, [sold]), packet(2, [{ ...bought, spent: "100" }])]) {
    const result = apply(first.feed, p);
    assert.equal(result.feed.gap, true);
    assert.deepEqual(result.trades, []);
  }
  const p = packet(1, [empty]);
  for (const bad of [
    null,
    {},
    packet(1, [empty, empty]),
    packet(1, [{ ...sold, spent: "9223372036854775808" }]),
    { ...p, economy: "other" },
    { ...p, observedAt: now - 86400001 },
    { ...p, changes: [null] },
    packet(1, [{ ...bought, filled: 1 }]),
  ]) {
    assert.equal(parsePacket(bad, now), null);
  }
});

test("loopback receiver, auth, origin, independent economies and JSON", async (t) => {
  const server = receiver(0);
  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  t.after(() => server.close());
  const url = "http://127.0.0.1:" + server.address().port;
  const html = await (await fetch(url)).text();
  assert.match(html, /<h1>GE Sync<\/h1>/);
  const code = html.match(/data-code="([^"]+)"/)[1];
  const [version, endpoint, key] = code.split(" ");
  assert.equal(version, "ge1");
  assert.equal(endpoint, url + "/offers");
  assert.match(key, /^[a-f0-9]{64}$/);
  const post = (body, token = key) =>
    fetch(url + "/offers", { method: "POST", headers: { authorization: "Bearer " + token }, body });
  assert.equal((await fetch(url, { headers: { origin: "https://example.org" } })).status, 403);
  assert.equal((await post("{}", "bad")).status, 401);
  assert.equal((await post("{")).status, 400);
  assert.equal((await post("x".repeat(100001))).status, 413);
  assert.equal((await post("é".repeat(50001))).status, 413);
  const p = packet(1, [bought], [open, bought]);
  for (const economy of ["hc", "main", "main"])
    assert.equal((await post(JSON.stringify({ ...p, economy }))).status, 204);
  const history = await (await fetch(url + "/history.json")).json();
  assert.equal(history.hc.trades.length, 1);
  assert.equal(history.main.trades.length, 1);
  assert.match(await (await fetch(url + "/status")).text(), /399 gp/);
});

test("mixed-price partial sale keeps cumulative GP across collection, retry and cancellation", () => {
  const offer = { ...selling, price: "59000", total: 20 };
  const first = { ...offer, filled: 1, spent: "59101" };
  const second = { ...offer, filled: 4, spent: "236101" };
  const baseline = apply(undefined, packet(1, [offer]));
  const progress = apply(baseline.feed, packet(2, [first], [first]));
  const partialPacket = packet(3, [second], [first, second, second], 1);
  const next = apply(progress.feed, partialPacket);
  assert.deepEqual(next.feed.slots, [second]);
  assert.equal(next.feed.gap, false);
  assert.equal(apply(next.feed, partialPacket), null);
  const cancelled = { ...second, state: "CANCELLED_SELL" };
  const done = apply(next.feed, packet(4, [empty], [cancelled, cancelled, empty], 4));
  assert.deepEqual([...progress.trades, ...next.trades, ...done.trades].map(t => [t.qty, t.grossGp]), [[4, "236101"]]);
  assert.deepEqual(done.feed.slots, [empty]);
  assert.equal(done.feed.gap, false);
});
