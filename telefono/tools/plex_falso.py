"""Servidor Plex falso para probar Surco en el emulador (solo GitHub Actions)."""
import io, json, math, struct, sys, wave, zlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse, parse_qs

ALBUMS = [("101", "BADモード", "宇多田ヒカル", "2022"), ("102", "FOR YOU", "山下達郎", "1982"), ("103", "Discovery", "Daft Punk", "2001")]
TRACKS = {}
for a, (ak, at, ar, yr) in enumerate(ALBUMS):
    for i in range(1, 4):
        rk = f"{ak}{i}"
        TRACKS[rk] = dict(ratingKey=rk, key=f"/library/metadata/{rk}", type="track", title=f"{at} {i}", index=i, parentIndex=1,
                          parentTitle=at, grandparentTitle=ar, parentRatingKey=ak, grandparentRatingKey=f"20{a}",
                          thumb=f"/library/metadata/{ak}/thumb/1", parentThumb=f"/library/metadata/{ak}/thumb/1",
                          duration=25000, addedAt=1700000000 + a, lastViewedAt=1700000000 + a,
                          Media=[dict(audioCodec="flac", bitrate=900, Part=[dict(key=f"/library/parts/{rk}/file.wav",
                              Stream=[dict(id=f"9{rk}", streamType=2, codec="pcm", bitDepth=16, samplingRate=44100, gain=-3.5, albumGain=-4.2, peak=0.98, albumPeak=0.99, loudness=-14.5)])])])

def album(ak, at, ar, yr, n):
    return dict(ratingKey=ak, key=f"/library/metadata/{ak}/children", type="album", title=at, parentTitle=ar, year=yr,
                parentRatingKey=f"20{n}", thumb=f"/library/metadata/{ak}/thumb/1", originallyAvailableAt=f"{yr}-12-08",
                addedAt=1700000000 + n)

ALB = [album(*x, n) for n, x in enumerate(ALBUMS)]

def wav(seed):
    buf = io.BytesIO()
    w = wave.open(buf, "wb"); w.setnchannels(2); w.setsampwidth(2); w.setframerate(44100)
    frames = bytearray()
    f = 220 * (1 + seed % 5)
    for n in range(44100 * 25):
        t = n / 44100
        env = min(1.0, (25 - t) / 4.0)  # fade-out propio en los últimos 4 s
        v = int(9000 * env * math.sin(2 * math.pi * f * t))
        frames += struct.pack("<hh", v, v)
    w.writeframes(bytes(frames)); w.close()
    return buf.getvalue()

WAV = {}

def png():
    raw = b"".join(b"\x00" + bytes([200, 120, 40]) * 64 for _ in range(64))
    def chunk(t, d): return struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d) & 0xffffffff)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", 64, 64, 8, 2, 0, 0, 0)) + chunk(b"IDAT", zlib.compress(raw)) + chunk(b"IEND", b"")

PNG = png()

class H(BaseHTTPRequestHandler):
    def send(self, body, ctype="application/json", code=200):
        if isinstance(body, (dict, list)): body = json.dumps(body).encode()
        rng = self.headers.get("Range")
        if rng and ctype.startswith("audio"):
            a, _, b = rng.replace("bytes=", "").partition("-")
            a = int(a); b = int(b) if b else len(body) - 1
            part = body[a:b + 1]
            self.send_response(206); self.send_header("Content-Range", f"bytes {a}-{b}/{len(body)}")
            self.send_header("Content-Type", ctype); self.send_header("Content-Length", str(len(part))); self.send_header("Accept-Ranges", "bytes")
            self.end_headers(); self.wfile.write(part); return
        self.send_response(code); self.send_header("Content-Type", ctype); self.send_header("Content-Length", str(len(body)))
        self.send_header("Accept-Ranges", "bytes"); self.end_headers(); self.wfile.write(body)

    def mc(self, **kw): self.send({"MediaContainer": kw})

    def do_GET(self):
        u = urlparse(self.path); p = u.path; q = parse_qs(u.query)
        sys.stderr.write(f"GET {self.path[:120]}\n")
        if p == "/identity": return self.mc(machineIdentifier="y")
        if p == "/library/sections": return self.mc(Directory=[dict(key="1", type="artist", title="Música")])
        if p == "/library/sections/1/all":
            t = q.get("type", [""])[0]
            if t == "9": return self.mc(Metadata=ALB)
            if t == "10": return self.mc(Metadata=list(TRACKS.values()))
            if t == "8": return self.mc(Metadata=[dict(ratingKey=f"20{n}", key=f"/library/metadata/20{n}/children", type="artist", title=a[2]) for n, a in enumerate(ALBUMS)])
        if p == "/playlists": return self.mc(Metadata=[])
        if p == "/hubs/search":
            return self.mc(Hub=[dict(type="album", Metadata=ALB), dict(type="track", Metadata=list(TRACKS.values()))])
        if p.startswith("/library/streams/") and p.endswith("/levels"):
            n = int(q.get("subsample", ["100"])[0])
            return self.mc(Level=[dict(v=(-12 if i < n * 0.84 else -12 - (i - n * 0.84) * 2)) for i in range(n)])
        if p.startswith("/library/metadata/"):
            parts = p.split("/")
            key = parts[3]
            if len(parts) > 4 and parts[4] == "thumb": return self.send(PNG, "image/png")
            if len(parts) > 4 and parts[4] in ("children", "allLeaves"):
                if key.startswith("20"):
                    n = int(key[2:])
                    if parts[4] == "children": return self.mc(Metadata=[ALB[n]])
                    return self.mc(Metadata=[t for t in TRACKS.values() if t["grandparentRatingKey"] == key])
                return self.mc(Metadata=[t for t in TRACKS.values() if t["parentRatingKey"] == key])
            if key in TRACKS: return self.mc(Metadata=[TRACKS[key]])
            for a in ALB:
                if a["ratingKey"] == key: return self.mc(Metadata=[a])
        if p == "/photo/:/transcode": return self.send(PNG, "image/png")
        if p.startswith("/library/parts/"):
            rk = p.split("/")[3]
            if rk not in WAV: WAV[rk] = wav(int(rk))
            return self.send(WAV[rk], "audio/wav")
        if p == "/:/scrobble": return self.send(b"", "text/plain")
        return self.send({"error": p}, code=404)

    def do_HEAD(self): self.do_GET()
    def log_message(self, *a): pass

ThreadingHTTPServer(("0.0.0.0", 32400), H).serve_forever()
