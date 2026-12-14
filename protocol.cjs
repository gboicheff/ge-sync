// Pure receiver logic. No RuneLite, database or website dependency.
const states = new Set(["EMPTY", "BUYING", "SELLING", "BOUGHT", "SOLD", "CANCELLED_BUY", "CANCELLED_SELL"]);
const integer = (n, max = Number.MAX_SAFE_INTEGER) => Number.isSafeInteger(n) && n >= 0 && n <= max;
const money = (s) => typeof s === "string" && /^(0|[1-9]\d{0,18})$/.test(s) && BigInt(s) <= 9223372036854775807n;
const terminal = (o) => ["BOUGHT", "SOLD", "CANCELLED_BUY", "CANCELLED_SELL"].includes(o.state);
const buy = (o) => ["BUYING", "BOUGHT", "CANCELLED_BUY"].includes(o.state);
const same = (a, b) => a.itemId === b.itemId && a.price === b.price && a.total === b.total && buy(a) === buy(b);

function valid(o) {
  if (
    !o ||
    !states.has(o.state) ||
    !integer(o.slot, 7) ||
    !integer(o.itemId, 2147483647) ||
    !integer(o.total, 2147483647) ||
    !integer(o.filled, o.total) ||
    !money(o.price) ||
    !money(o.spent)
  )
    return false;
  if (o.state === "EMPTY") return !o.itemId && !o.total && o.price === "0" && o.spent === "0";
  if (!o.itemId || !o.total || o.price === "0" || (!o.filled ? o.spent !== "0" : BigInt(o.spent) < BigInt(o.filled)))
    return false;
  return !["BOUGHT", "SOLD"].includes(o.state) || o.filled === o.total;
}

function parsePacket(p, now) {
  const recent = (t) => integer(t, now + 120000) && t >= now - 86400000;
  if (
    !p ||
    p.schema !== "ge-events/1" ||
    !["main", "hc"].includes(p.economy) ||
    typeof p.stream !== "string" ||
    !/^[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}$/.test(p.stream) ||
    !integer(p.batch) ||
    !p.batch ||
    !recent(p.observedAt) ||
    !Array.isArray(p.slots) ||
    p.slots.length > 8 ||
    !p.slots.every(valid) ||
    new Set(p.slots.map((o) => o.slot)).size !== p.slots.length ||
    !Array.isArray(p.changes) ||
    p.changes.length > 256
  )
    return null;
  let sequence = 0;
  for (const c of p.changes) {
    if (
      !c ||
      !integer(c.sequence) ||
      c.sequence <= sequence ||
      !recent(c.observedAt) ||
      c.observedAt > p.observedAt ||
      !valid(c.offer)
    )
      return null;
    sequence = c.sequence;
  }
  return p;
}

function advanceFeed(prev, p, now) {
  const resumed = prev?.stream === p.stream;
  if (resumed ? p.batch <= prev.batch : prev && (p.observedAt <= prev.observedAt || prev.retired.includes(p.stream)))
    return null;
  let sequence = resumed ? prev.sequence : 0;
  let discontinuity = p.batch !== (resumed ? prev.batch + 1 : 1);
  let gap = !!prev?.gap || discontinuity;
  const slots = new Map(prev?.slots.map((o) => [o.slot, o]));
  const trades = [];
  function apply(raw, time, snapshot) {
    const { slot, state, itemId, total, filled, price, spent } = raw;
    const o = { slot, state, itemId, total, filled, price, spent };
    const old = slots.get(slot);
    slots.set(slot, o);
    if (
      old &&
      old.state !== "EMPTY" &&
      !terminal(old) &&
      (!same(old, o) || old.filled > filled || BigInt(old.spent) > BigInt(spent))
    )
      gap = true;
    if (!terminal(o) || !filled) return;
    if (old && terminal(old) && same(old, o) && old.filled === filled && old.spent === spent) return;
    // Never turn an unexplained terminal or a regression into a transaction.
    if (
      !old ||
      !same(old, o) ||
      terminal(old) ||
      old.filled > filled ||
      BigInt(old.spent) > BigInt(spent) ||
      (filled === old.filled && spent !== old.spent) ||
      discontinuity
    ) {
      if (prev || !snapshot) gap = true;
      return;
    }
    trades.push({ slot, itemId, buy: buy(o), qty: filled, grossGp: spent, time, inferred: snapshot });
  }
  for (const c of p.changes) {
    if (c.sequence <= sequence) continue;
    if (c.sequence !== sequence + 1) gap = discontinuity = true;
    sequence = c.sequence;
    apply(c.offer, c.observedAt, false);
  }
  for (const o of p.slots) apply(o, p.observedAt, true);
  const retired = !prev ? [] : resumed ? prev.retired : [...prev.retired, prev.stream].slice(-64);
  return {
    feed: {
      stream: p.stream,
      batch: p.batch,
      sequence,
      retired,
      gap,
      observedAt: p.observedAt,
      receivedAt: now,
      unknown: [...slots.keys()].filter((id) => !p.slots.some((o) => o.slot === id)),
      slots: [...slots.values()].sort((a, b) => a.slot - b.slot),
    },
    trades,
  };
}

module.exports = { parsePacket, advanceFeed };
