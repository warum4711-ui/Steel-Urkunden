/* Synchronisations-Server für Steel_RWE (Windows) – gleiche Schnittstelle wie die Android-App */
const http = require("http"), fs = require("fs"), path = require("path"), os = require("os");

function createSync(opt){
  const port = opt.port || 47821, dir = opt.dir; fs.mkdirSync(dir, {recursive:true});
  const peers = new Map(), incoming = [];
  let name = os.hostname(), server = null, bonjour = null, browser = null;
  const f = n => path.join(dir, n.replace(/[^A-Za-z0-9_.-]/g, "_"));
  const read = p => { try{ return fs.readFileSync(p, "utf8"); }catch(e){ return null; } };
  const reply = (res, code, body) => { res.writeHead(code, {"Content-Type":"application/json; charset=utf-8", "Access-Control-Allow-Origin":"*",
    "Access-Control-Allow-Methods":"GET, POST, OPTIONS", "Access-Control-Allow-Headers":"Content-Type"}); res.end(body); };
  function handler(req, res){
    const u = new URL(req.url, "http://x"), id = u.searchParams.get("id") || "";
    if(req.method==="OPTIONS") return reply(res, 204, "");
    if(u.pathname==="/info"){ const idx = read(f("index.json")); return reply(res, 200, JSON.stringify({name, app:"Steel_RWE", platform:"Windows", bewerbe: idx ? JSON.parse(idx) : []})); }
    if(u.pathname==="/bewerb" && req.method==="GET"){ const b = read(f("bw_"+id+".json")); return reply(res, b ? 200 : 404, b || "{}"); }
    if(u.pathname==="/bewerb" && req.method==="POST" && id){
      const chunks = []; req.on("data", c => chunks.push(c)); req.on("end", () => {
        fs.writeFileSync(f("in_"+id+".json"), Buffer.concat(chunks).toString("utf8")); if(!incoming.includes(id)) incoming.push(id);
        reply(res, 200, '{"ok":true}'); if(opt.onIncoming) opt.onIncoming(id); });
      return;
    }
    reply(res, 404, "{}");
  }
  function startMdns(){
    if(opt.noMdns) return;
    try{
      const { Bonjour } = require("bonjour-service");
      if(bonjour){ try{ bonjour.unpublishAll(); bonjour.destroy(); }catch(e){} }
      bonjour = new Bonjour(); peers.clear();
      const own = "Steel_RWE " + name;
      bonjour.publish({name: own, type: "steelrwe", protocol: "tcp", port});
      browser = bonjour.find({type: "steelrwe", protocol: "tcp"});
      browser.on("up", s => { if(s.name===own) return; const a = (s.addresses||[]).find(x => /^\d+\.\d+\.\d+\.\d+$/.test(x)) || s.referer && s.referer.address;
        if(a) peers.set(s.name, {name: s.name.replace(/^Steel_RWE /, ""), host: a, port: s.port}); });
      browser.on("down", s => peers.delete(s.name));
    }catch(e){ console.warn("mDNS nicht verfügbar:", e.message); }
  }
  return {
    start(n){ if(n && n.trim()) name = n.trim(); if(!server){ server = http.createServer(handler); server.on("error", e => console.warn(e.message)); server.listen(port, "0.0.0.0"); } startMdns(); },
    stop(){ try{ server && server.close(); }catch(e){} try{ bonjour && bonjour.destroy(); }catch(e){} },
    peers(){ return JSON.stringify([...peers.values()].concat(opt.staticPeers||[])); },
    addresses(){
      const out = [];
      for(const [n, l] of Object.entries(os.networkInterfaces())) for(const a of l||[]){
        if(a.family!=="IPv4" && a.family!==4) continue; if(a.internal || a.address.startsWith("169.254.")) continue;
        const nm = n.toLowerCase(); if(/vethernet|virtualbox|vmware|hyper-v|docker|wsl|loopback|tailscale|zerotier|vpn|tap|tun|bluetooth/.test(nm)) continue;
        let r = 0; if(/wlan|wi-?fi|wireless|ethernet|lan/.test(nm)) r += 100;
        if(a.address.startsWith("192.168.")) r += 30; else if(a.address.startsWith("10.") || /^172\.(1[6-9]|2\d|3[01])\./.test(a.address)) r += 20;
        out.push({ip:a.address, r});
      }
      return out.sort((x,y)=>y.r-x.r).map(x=>x.ip);
    },
    address(){ const l = this.addresses(); return l.length ? l[0] + ":" + port : ""; },
    putIndex(j){ fs.writeFileSync(f("index.json"), j); },
    putBewerb(id, j){ fs.writeFileSync(f("bw_"+id+".json"), j); },
    takeIncoming(){ const out = []; while(incoming.length){ const id = incoming.shift(), s = read(f("in_"+id+".json")); if(s) out.push({id, json:s}); try{ fs.unlinkSync(f("in_"+id+".json")); }catch(e){} } return JSON.stringify(out); },
    defaultName(){ return os.hostname(); }
  };
}
module.exports = { createSync };
