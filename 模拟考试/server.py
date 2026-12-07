import http.server, socketserver, os, json, time, urllib.parse

ROOT = os.path.dirname(os.path.abspath(__file__))
LOG = os.path.join(ROOT, 'marks.log')
PORT = 8899

class Handler(http.server.SimpleHTTPRequestHandler):
    def __init__(self, *a, **kw):
        super().__init__(*a, directory=ROOT, **kw)

    def end_headers(self):
        self.send_header('Cache-Control', 'no-store, no-cache, must-revalidate, max-age=0')
        super().end_headers()

    def do_GET(self):
        if self.path.startswith('/mark'):
            q = urllib.parse.urlparse(self.path).query
            p = dict(urllib.parse.parse_qsl(q))
            rec = {'recv': int(time.time() * 1000), **p}
            with open(LOG, 'a', encoding='utf-8') as f:
                f.write(json.dumps(rec, ensure_ascii=False) + '\n')
            self.send_response(204)
            self.send_header('Access-Control-Allow-Origin', '*')
            self.end_headers()
            return
        super().do_GET()

    def log_message(self, fmt, *args):
        if not self.path.startswith('/mark'):
            print('[%s] %s' % (time.strftime('%H:%M:%S'), fmt % args), flush=True)

socketserver.TCPServer.allow_reuse_address = True
with socketserver.ThreadingTCPServer(('0.0.0.0', PORT), Handler) as httpd:
    print('serving on', PORT, flush=True)
    httpd.serve_forever()

