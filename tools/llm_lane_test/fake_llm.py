import http.server, socketserver, threading, time, json, sys
from urllib.parse import urlparse, parse_qs
# Ports from the command line (chat lane, life lane); none - 8080 8081. Core 08.12: tools\outfit_test\run.ps1 starts it on free ports
# of its own - the owner's models keep 8080 / 8081; owner quiz 14.12 evening: tools\llm_lane_test\run.ps1 too.
# GET /props - {"total_slots": N} like llama-server (owner quiz 14.12 evening; N set by GET /mode?slots=N, default 1);
#   GET /mode?props=error - HTTP 500, /mode?props=nofield - an answer without total_slots, /mode?props=ok - back to normal.
# GET /hits - the generations seen; GET /spans - every generation [port, start, end or 0, user, aborted]; GET /active - the
#   generations running now and the most at once per port; GET /reset - forget them all.
PORTS = [int(a) for a in sys.argv[1:3]] or [8080, 8081]
lock = threading.Lock()
hits = {p: [] for p in PORTS}
spans = []
active = {p: 0 for p in PORTS}
most = {p: 0 for p in PORTS}
mode = {'slots': 1, 'props': 'ok'}
DELAY = {p: d for p, d in zip(PORTS, (1.5, 1.0))}
def make(port):
    class H(http.server.BaseHTTPRequestHandler):
        protocol_version = 'HTTP/1.1'
        def log_message(self, *a): pass
        def reply(self, obj, code=200):
            b = json.dumps(obj).encode(); self.send_response(code); self.send_header('Content-Type', 'application/json'); self.send_header('Content-Length', str(len(b))); self.end_headers(); self.wfile.write(b)
        def do_GET(self):
            url = urlparse(self.path)
            if url.path == '/hits':
                with lock: return self.reply(hits)
            if url.path == '/spans':
                with lock: return self.reply(spans)
            if url.path == '/active':
                with lock: return self.reply({'active': active, 'most': most})
            if url.path == '/reset':
                with lock:
                    for p in PORTS: hits[p].clear(); most[p] = active[p]
                    spans.clear()
                return self.reply({'ok': True})
            if url.path == '/mode':
                q = parse_qs(url.query)
                with lock:
                    if 'slots' in q: mode['slots'] = int(q['slots'][0])
                    if 'props' in q: mode['props'] = q['props'][0]
                return self.reply(mode)
            if url.path == '/props':
                with lock: m = dict(mode)
                if m['props'] == 'error': return self.reply({'error': 'fake'}, 500)
                if m['props'] == 'nofield': return self.reply({'default_generation_settings': {'n_ctx': 8192}})
                return self.reply({'default_generation_settings': {'n_ctx': 8192}, 'total_slots': m['slots'], 'model_path': 'fake.gguf'})
            self.reply({'status': 'ok'})
        def do_POST(self):
            n = int(self.headers.get('Content-Length', 0)); body = json.loads(self.rfile.read(n))
            user = body['messages'][-1]['content'][:30]
            with lock:
                hit = len(hits[port]); hits[port].append((round(time.time(), 2), user))
                span = [port, round(time.time(), 3), 0, user, False]; spans.append(span)
                active[port] += 1; most[port] = max(most[port], active[port])
            try:
                self.send_response(200); self.send_header('Content-Type', 'text/event-stream'); self.send_header('Transfer-Encoding', 'chunked'); self.end_headers()
                content = '{"cause":"x","fix":"nothing","lesson":"y","memory":"m","affinity":0,"trust":0,"notable":false,"chronicle":"","legend":"l"}'
                # Core 08.12: the OUTFIT question (AiOutfit.question) - a valid pick; the keyword OUTSIDE in it - a number out of the list,
                # GARBAGE - not a number (both keep the code's choice), SILENT - an empty answer (no answer: asked again later).
                full = body['messages'][-1]['content']
                if 'комплект собирать' in full:
                    content = '{"choice": 9}' if 'OUTSIDE' in full else '{"choice": "мусор"}' if 'GARBAGE' in full else '' if 'SILENT' in full else '{"choice": 2}'
                steps = 10
                for i in range(steps):
                    time.sleep(DELAY[port] / steps)
                    part = content[i*len(content)//steps:(i+1)*len(content)//steps]
                    chunk = 'data: ' + json.dumps({"choices": [{"delta": {"content": part}}]}) + '\n\n'
                    data = chunk.encode(); self.wfile.write(b'%x\r\n%s\r\n' % (len(data), data)); self.wfile.flush()
                data = b'data: [DONE]\n\n'; self.wfile.write(b'%x\r\n%s\r\n' % (len(data), data)); self.wfile.write(b'0\r\n\r\n'); self.wfile.flush()
            except Exception:
                with lock:
                    # Its own hit (two slots run at once - the last one may be another generation's).
                    if hit < len(hits[port]) and hits[port][hit][1] == user: hits[port][hit] = hits[port][hit] + ('ABORTED',)
                    span[4] = True
            finally:
                with lock:
                    span[2] = round(time.time(), 3); active[port] -= 1
    return H
# No address reuse: a port someone else listens on (the owner's model) makes the fake fail instead of sharing it.
class S(socketserver.ThreadingMixIn, http.server.HTTPServer): daemon_threads = True; allow_reuse_address = False
for p in PORTS:
    threading.Thread(target=S(('127.0.0.1', p), make(p)).serve_forever, daemon=True).start()
print('up', flush=True)
while True: time.sleep(1)
