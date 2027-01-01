"""Loopback-only HTTPS server for self-generated silent QA audio. Never external music."""
import http.server, ssl, sys
from pathlib import Path
class Handler(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path not in ('/sona_test.wav','/sona_saved.wav'):
            self.send_error(404);return
        p=Path('/tmp/sona_test.wav')
        if not p.is_file():
            self.send_error(404);return
        data=p.read_bytes()
        self.send_response(200)
        self.send_header('Content-Type','audio/wav')
        self.send_header('Content-Length',str(len(data)))
        self.end_headers()
        self.wfile.write(data)
server=http.server.ThreadingHTTPServer(('127.0.0.1',18843),Handler)
ctx=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
ctx.load_cert_chain(sys.argv[1],sys.argv[2])
server.socket=ctx.wrap_socket(server.socket,server_side=True)
server.serve_forever()
