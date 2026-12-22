# An origin for the probes: GET /hello a text, GET /greeting a JSON object, GET /status/N that
# status; any other request answers the method, the Content-Type, Content-Length and
# Transfer-Encoding it was sent and the body (/echo), or the body as it came with its content
# type (/back).
import http.server, sys

class Handler(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    def body(self):
        te = self.headers.get("Transfer-Encoding", "")
        if "chunked" in te.lower():
            body = b""
            while True:
                size = int(self.rfile.readline().strip().split(b";")[0], 16)
                if size == 0:
                    self.rfile.readline()
                    break
                body += self.rfile.read(size)
                self.rfile.readline()
            return body
        return self.rfile.read(int(self.headers.get("Content-Length", "0")))
    def reply(self, status, type, out):
        self.send_response(status)
        if type:
            self.send_header("Content-Type", type)
        self.send_header("Content-Length", str(len(out)))
        self.end_headers()
        self.wfile.write(out)
    def any(self):
        body = self.body()
        if self.path.startswith("/status/"):
            self.reply(int(self.path[8:]), "text/plain", b"refused")
        elif self.path == "/hello":
            self.reply(200, None, b"hello-from-fetch")
        elif self.path == "/greeting" and self.command == "GET":
            self.reply(200, "application/json", b'{"name":"origin","message":"Hello"}')
        elif self.path == "/back":
            self.reply(200, self.headers.get("Content-Type"), body)
        else:
            text = "%s %s type=%s length=%s te=%s accept=%s body=%s" % (self.command, self.path, self.headers.get("Content-Type"),
                    self.headers.get("Content-Length"), self.headers.get("Transfer-Encoding"), self.headers.get("Accept"), body.decode("utf-8", "replace"))
            self.reply(200, "text/plain;charset=UTF-8", text.encode("utf-8"))
    do_GET = any
    do_POST = any
    do_PUT = any
    do_PATCH = any
    do_DELETE = any
    def log_message(self, format, *args):
        sys.stderr.write("%s\n" % (format % args))

http.server.ThreadingHTTPServer(("127.0.0.1", int(sys.argv[1])), Handler).serve_forever()
