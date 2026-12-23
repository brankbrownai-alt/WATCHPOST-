#!/usr/bin/env python3
"""Watchpost PC master. Phones connect with the Watchpost Android app."""
import io, json, re, subprocess, time, webbrowser
import segno
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse, parse_qs

PORT = 8443
cams = {}  # id -> {name, jpg, seen, motion, cmds}

HEAD = """<!doctype html><meta charset=utf-8><meta name=viewport content="width=device-width,initial-scale=1">
<title>Watchpost</title><style>
@import url(https://fonts.googleapis.com/css2?family=Chakra+Petch:wght@500;700&display=swap);
:root{--bg:#0c2230;--panel:#143447;--ink:#eaf4f4;--dim:#8fb0bd;--live:#48d6b5;--alarm:#ffb230}
*{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--ink);font:15px system-ui,sans-serif}
header{display:flex;gap:12px;align-items:center;flex-wrap:wrap;padding:14px 18px}
h1{font:700 22px 'Chakra Petch',sans-serif;margin:0 auto 0 0}
button,input{font:inherit;border-radius:6px;border:1px solid #2d566d;background:var(--panel);color:var(--ink);padding:9px 13px}
button{cursor:pointer}button:hover,button.on{border-color:var(--live)}
</style>"""

VIEW = HEAD + """<style>#grid{display:grid;gap:14px;padding:0 18px;grid-template-columns:repeat(auto-fill,minmax(min(100%,380px),1fr))}
.cam{background:var(--panel);border:2px solid transparent;border-radius:8px;overflow:hidden}.cam.hit{border-color:var(--alarm)}
.cam img{width:100%;aspect-ratio:4/3;object-fit:contain;background:#000;display:block}
.cam div{display:flex;gap:6px;flex-wrap:wrap;padding:10px}.cam b{flex:1 0 100%;font:500 17px 'Chakra Petch',sans-serif}
#log{display:flex;gap:10px;overflow-x:auto;padding:18px}#log figure{margin:0;color:var(--alarm)}#log img{width:160px;display:block}
p{padding:0 18px;color:var(--dim)}</style>
<header><h1>Watchpost</h1><button id=al>Turn on alerts</button></header>
<p id=help></p><div id=qr style="margin:0 18px 14px;width:max-content;background:#fff;padding:8px"></div>
<div id=grid></div><p>Motion snapshots (tap to save)</p><div id=log></div>
<script>
const $=i=>document.getElementById(i),tiles={};let alerts=false,ac,qrFor='';
const el=(t,txt)=>{const e=document.createElement(t);if(txt)e.textContent=txt;return e};
$('al').onclick=()=>{alerts=!alerts;ac=ac||new AudioContext();window.Notification&&Notification.requestPermission();
 $('al').className=alerts?'on':'';$('al').textContent=alerts?'Alerts on':'Turn on alerts'};
function save(url,name){const a=el('a');a.href=url;a.download=name;a.click()}
function make(id){const t={d:el('section'),img:el('img'),b:el('b'),at:0},bar=el('div');t.d.className='cam';bar.append(t.b);
 const btn=(n,f)=>{const x=el('button',n);x.onclick=()=>f(x);bar.append(x)};
 for(const [n,c] of [['Siren','siren'],['Flip','flip'],['Torch','torch'],['Night','night']])
  btn(n,()=>fetch(`/cmd?id=${id}&c=${c}`,{method:'POST'}));
 btn('Photo',()=>save(t.img.src,t.b.textContent+'.jpg'));
 btn('Record',x=>{if(t.rec){t.rec.stop();t.rec=null;x.textContent='Record';x.className='';return}
  const c=el('canvas'),parts=[];c.width=t.img.naturalWidth;c.height=t.img.naturalHeight;
  const g=c.getContext('2d'),tm=setInterval(()=>g.drawImage(t.img,0,0,c.width,c.height),100),r=new MediaRecorder(c.captureStream(10));
  r.ondataavailable=e=>parts.push(e.data);
  r.onstop=()=>{clearInterval(tm);save(URL.createObjectURL(new Blob(parts,{type:r.mimeType})),t.b.textContent+(r.mimeType.includes('mp4')?'.mp4':'.webm'))};
  r.start();t.rec=r;x.textContent='Stop recording';x.className='on'});
 t.d.append(t.img,bar);$('grid').append(t.d);return tiles[id]=t}
function alarm(t){t.at=Date.now();const c=el('canvas');c.width=320;c.height=240;c.getContext('2d').drawImage(t.img,0,0,320,240);
 const u=c.toDataURL('image/jpeg'),f=el('figure'),i=el('img'),time=new Date().toLocaleTimeString();i.src=u;
 i.onclick=()=>save(u,'motion.jpg');f.append(i,el('figcaption',t.b.textContent+', '+time));$('log').prepend(f);
 while($('log').children.length>30)$('log').lastChild.remove();
 if(alerts){const o=ac.createOscillator();o.connect(ac.destination);o.start();o.stop(ac.currentTime+.25);
  try{new Notification('Motion: '+t.b.textContent)}catch(e){}}}
async function list(){try{const d=await (await fetch('/list')).json();
 const urls=d.ips.map(i=>`http://${i}:%PORT%`);
 $('help').textContent=urls.length?'On each phone, open Watchpost and tap Be a camera: scan QR. Click the code to try another address. Or type '+d.ips.join(' or '):'Turn on Wi-Fi, hotspot or USB tethering.';
 if(urls.join()!=qrFor){qrFor=urls.join();let n=0;const q=el('img');q.width=180;const show=()=>q.src='/qr?u='+encodeURIComponent(urls[n%urls.length]);
  q.onclick=()=>{n++;show()};if(urls.length){show();$('qr').replaceChildren(q)}}
 for(const c of d.cams){const t=tiles[c.id]||make(c.id);t.b.textContent=c.name+(c.live?'':' (offline)');
  t.d.classList.toggle('hit',c.motion&&c.live);
  if(c.live){t.img.onload=()=>{if(c.motion&&Date.now()-t.at>10000)alarm(t)};t.img.src=`/f?id=${c.id}&t=${Date.now()}`}}
 }catch(e){$('help').textContent='Hub is not answering. Check that Watchpost is still open on the PC.'}
 setTimeout(list,300)}
list();
</script>"""


def ips():
    """Every IPv4 address of this machine: Wi-Fi, USB tether, Bluetooth tether."""
    out = ""
    for cmd in (["ipconfig"], ["ip", "-4", "addr"], ["ifconfig"]):
        try:
            out = subprocess.run(cmd, capture_output=True, text=True, errors="ignore").stdout
        except OSError:
            continue
        found = re.findall(r"(?:IPv4[^:\n]*:|inet (?:addr:)?)\s*([\d.]+)", out)
        if found:
            return sorted({i for i in found if not i.startswith(("127.", "169.254."))})
    return []


class Hub(BaseHTTPRequestHandler):
    def log_message(self, *a):
        pass

    def send(self, body, kind="application/json"):
        if not isinstance(body, bytes):
            body = (body if isinstance(body, str) else json.dumps(body)).encode()
        self.send_response(200)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        if self.path.startswith("/frame"):
            self.send_header("Access-Control-Allow-Origin", "*")
            self.send_header("Access-Control-Allow-Headers", "Content-Type")
        self.end_headers()
        self.wfile.write(body)

    def do_OPTIONS(self):
        self.send([])

    def do_GET(self):
        u = urlparse(self.path)
        q = {k: v[0] for k, v in parse_qs(u.query).items()}
        if u.path == "/":
            self.send(VIEW.replace("%PORT%", str(PORT)), "text/html")
        elif u.path == "/qr" and q.get("u"):
            b = io.BytesIO()
            segno.make(q["u"][:200]).save(b, kind="svg", scale=6)
            self.send(b.getvalue(), "image/svg+xml")
        elif u.path == "/list":
            now = time.time()
            self.send({"ips": ips(), "cams": [
                {"id": i, "name": c["name"], "motion": c["motion"], "live": now - c["seen"] < 5}
                for i, c in list(cams.items())]})
        elif u.path == "/f" and q.get("id") in cams:
            self.send(cams[q["id"]]["jpg"], "image/jpeg")
        else:
            self.send_error(404)

    def do_POST(self):
        u = urlparse(self.path)
        q = {k: v[0] for k, v in parse_qs(u.query).items()}
        i = q.get("id", "")
        size = int(self.headers.get("Content-Length") or 0)
        if not re.fullmatch(r"[a-z0-9]{1,12}", i) or size > 2_000_000:
            return self.send_error(400)
        data = self.rfile.read(size)
        if u.path == "/frame":
            c = cams.setdefault(i, {"cmds": []})
            c.update(name=q.get("name", "Camera")[:30], jpg=data, seen=time.time(), motion=q.get("m") == "1")
            cmds, c["cmds"] = c["cmds"], []
            self.send(cmds)
        elif u.path == "/cmd" and i in cams and q.get("c") in ("siren", "flip", "torch", "night"):
            cams[i]["cmds"].append(q["c"])
            self.send([])
        else:
            self.send_error(404)


if __name__ == "__main__":
    url = f"http://localhost:{PORT}"
    try:
        srv = ThreadingHTTPServer(("0.0.0.0", PORT), Hub)
    except OSError:
        raise SystemExit(input(f"Port {PORT} is busy. Is Watchpost already open? Press Enter."))
    print(f"Watchpost is running at {url}. Close this window to stop.")
    webbrowser.open(url)
    srv.serve_forever()
