// Standalone loopback test destination. Never talks to the hosted site or reads RuneLite files.
const { createServer } = require("node:http");
const { randomBytes } = require("node:crypto");
const { advanceFeed, parsePacket } = require("./protocol.cjs");
function receiver(port = 3019) {
  const key = randomBytes(32).toString("hex");
  const streams = { main: { trades: [] }, hc: { trades: [] } };
  const n = (v) => BigInt(v).toLocaleString("en-US");
  const time = (t) => new Date(t).toLocaleString("en-US");

  function report(world) {
    const { feed, trades } = streams[world];
    if (!feed) return "<p>Waiting for the first snapshot…</p>";
    return `<p>${Date.now() - feed.observedAt > 75000 ? "Last known" : "Connected"} · ${time(feed.observedAt)} · ${trades.length} trades · GP before any tax estimate</p>
 ${feed.gap ? "<p>Some changes were missed.</p>" : ""}
 <section>${feed.slots.map((o) => (feed.unknown.includes(o.slot) ? `<article>Slot ${o.slot + 1} · Unknown</article>` : `<article>Slot ${o.slot + 1} · ${o.state}<br>${o.itemId ? `Item #${o.itemId} · ${n(o.price)} gp<br>${n(o.filled)} / ${n(o.total)} filled` : ""}</article>`)).join("")}</section>
 ${trades
   .slice(-20)
   .reverse()
   .map(
     (t) =>
       `<p>${time(t.time)} · ${t.buy ? "Bought" : "Sold"} ${n(t.qty)} × #${t.itemId} · ${n(t.grossGp)} gp reported ${t.inferred ? "(inferred from snapshot)" : ""}</p>`,
   )
   .join("")}`;
  }

  return createServer(async (req, res) => {
    const host = "127.0.0.1:" + (port || req.socket.localPort);
    res.setHeader("Cache-Control", "no-store");
    res.setHeader(
      "Content-Security-Policy",
      "default-src 'none'; style-src 'unsafe-inline'; script-src 'self'; connect-src 'self'; frame-ancestors 'none'",
    );
    const reply = (code, data = "", type = "text/plain") => {
      res.writeHead(code, { "Content-Type": type + "; charset=utf-8" });
      res.end(data);
    };
    if (
      req.headers.host !== host ||
      (req.headers.origin && req.headers.origin !== "http://" + host)
    )
      return reply(403);
    if (req.method === "POST" && req.url === "/offers") {
      if (req.headers.authorization !== "Bearer " + key) return reply(401);
      let body = "";
      try {
        req.setEncoding("utf8");
        let bytes = 0;
        for await (const chunk of req) {
          bytes += Buffer.byteLength(chunk);
          if (bytes > 100000) return reply(413);
          body += chunk;
        }
        const now = Date.now(),
          p = parsePacket(JSON.parse(body), now);
        if (!p) return reply(400);
        const state = streams[p.economy];
        const next = advanceFeed(state.feed, p, now);
        if (next) {
          state.feed = next.feed;
          state.trades = state.trades.concat(next.trades).slice(-5000);
        }
        return reply(204);
      } catch {
        return reply(400);
      }
    }
    if (req.method !== "GET") return reply(405);
    if (req.url === "/status")
      return reply(200, report("main") + (streams.hc.feed ? "<h2>Hardcore</h2>" + report("hc") : ""), "text/html");
    if (req.url === "/history.json") return reply(200, JSON.stringify(streams), "application/json");
    if (req.url === "/view.js")
      return reply(
        200,
        `
 document.querySelector("button").onclick=async e=>{
 const b=e.currentTarget;
 try{await navigator.clipboard.writeText(b.dataset.code);b.textContent="Copied"}catch{prompt("Copy your private connection code",b.dataset.code)}
 };
 async function update(){try{const r=await fetch("/status");if(!r.ok)throw Error();document.querySelector("main").innerHTML=await r.text()}catch{document.querySelector("main").textContent="Receiver offline. Reload after restarting."}}
 setInterval(update,2500);update();`,
        "text/javascript",
      );
    if (req.url !== "/") return reply(404);
    return reply(
      200,
      `<!doctype html><meta charset="utf-8"><title>GE Sync · Local receiver</title>
 <style>body{background:#181510;color:#eee2c8;font:16px/1.6 system-ui;max-width:940px;margin:5vh auto;padding:16px}h1,code,a{color:#ffd84a}section{display:grid;grid-template-columns:repeat(auto-fit,minmax(190px,1fr));gap:10px}article,aside{padding:16px;background:#30291e;border:1px solid #675740;border-radius:8px}button{padding:10px 14px;background:#ffd84a;border:none;border-radius:6px;cursor:pointer}</style>
 <h1>GE Sync</h1><aside>In RuneLite’s developer client, enable GE Sync. Open the GE Sync sidebar (gold coin with teal arrows) while logged in. Check your detected character, paste the private code, select Enable syncing, check the destination below and select Confirm syncing in the sidebar.
 <p><code>http://${host}/offers</code> &nbsp; <button data-code="ge1 http://${host}/offers ${key}">Copy connection code</button></p>
 Private to this machine only. Anyone on this machine can read this page. History resets when this server stops. <a href="/history.json" download>Download JSON</a></aside>
 <h2>Main game</h2><main></main><script src="/view.js"></script>`,
      "text/html",
    );
  });
}

module.exports = receiver;
if (require.main === module) {
  receiver().listen(3019, "127.0.0.1", () => console.log("Open http://127.0.0.1:3019"));
}
