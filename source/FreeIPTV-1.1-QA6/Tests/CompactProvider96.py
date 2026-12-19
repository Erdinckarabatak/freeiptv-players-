"""Local synthetic provider. It never contacts external servers."""
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path!="/playlist.m3u":
            self.send_error(404)
            return
        data=("#EXTM3U\n#EXTINF:-1 group-title=\"TV\",Live\nhttp://10.0.2.2:18996/live/1.m3u8\n"
              "#EXTINF:-1 group-title=\"Movies\",Movie\nhttp://10.0.2.2:18996/movie/2.mp4\n").encode()
        self.send_response(200);self.send_header("Content-Length",str(len(data)));self.end_headers();self.wfile.write(data)
if __name__=="__main__":
    ThreadingHTTPServer(("127.0.0.1",18996),Handler).serve_forever()
