import http.server, socketserver, threading, time, json, sys
hits = {8080: [], 8081: []}
DELAY = {8080: 1.5, 8081: 1.0}
def make(port):
    class H(http.server.BaseHTTPRequestHandler):
        protocol_version = 'HTTP/1.1'
        def log_message(self, *a): pass
        def do_GET(self):
            if self.path == '/hits':
                b = json.dumps(hits).encode(); self.send_response(200); self.send_header('Content-Length', str(len(b))); self.end_headers(); self.wfile.write(b); return
            b = b'{"status":"ok"}'; self.send_response(200); self.send_header('Content-Length', str(len(b))); self.end_headers(); self.wfile.write(b)
        def do_POST(self):
            n = int(self.headers.get('Content-Length', 0)); body = json.loads(self.rfile.read(n))
            user = body['messages'][-1]['content'][:30]
            hits[port].append((round(time.time(), 2), user))
            self.send_response(200); self.send_header('Content-Type', 'text/event-stream'); self.send_header('Transfer-Encoding', 'chunked'); self.end_headers()
            content = '{"cause":"x","fix":"nothing","lesson":"y","memory":"m","affinity":0,"trust":0,"notable":false,"chronicle":"","legend":"l"}'
            try:
                steps = 10
                for i in range(steps):
                    time.sleep(DELAY[port] / steps)
                    part = content[i*len(content)//steps:(i+1)*len(content)//steps]
                    chunk = 'data: ' + json.dumps({"choices": [{"delta": {"content": part}}]}) + '\n\n'
                    data = chunk.encode(); self.wfile.write(b'%x\r\n%s\r\n' % (len(data), data)); self.wfile.flush()
                data = b'data: [DONE]\n\n'; self.wfile.write(b'%x\r\n%s\r\n' % (len(data), data)); self.wfile.write(b'0\r\n\r\n'); self.wfile.flush()
            except Exception:
                hits[port][-1] = hits[port][-1] + ('ABORTED',)
    return H
class S(socketserver.ThreadingMixIn, http.server.HTTPServer): daemon_threads = True; allow_reuse_address = True
for p in (8080, 8081):
    threading.Thread(target=S(('127.0.0.1', p), make(p)).serve_forever, daemon=True).start()
print('up', flush=True)
while True: time.sleep(1)
