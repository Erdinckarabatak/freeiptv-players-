"""Only synthetic loopback content for the isolated emulator QA94."""
from http.server import ThreadingHTTPServer,BaseHTTPRequestHandler
from pathlib import Path
from urllib.parse import urlsplit,parse_qs
import json,re
data=Path(__file__).with_name("qa94-short.mp4").read_bytes()
class Handler(BaseHTTPRequestHandler):
 def do_GET(self):
  url=urlsplit(self.path)
  if url.path=="/player_api.php":
   action=parse_qs(url.query).get("action",[""])[0]
   if action=="get_series_info":
    eps=[{"id":str(i),"season":s,"episode_num":e,"container_extension":"mp4","direct_source":f"http://10.0.2.2:18994/episode/{i}.mp4"} for i,s,e in [(1,1,1),(2,1,2),(3,2,1)]]
    body={"info":{"plot":"QA"},"episodes":{"1":eps[:2],"2":eps[2:]}}
   elif action=="":body={"user_info":{"auth":1,"status":"Active"}}
   else:body=[]
   b=json.dumps(body).encode();self.send_response(200);self.send_header("Content-Type","application/json");self.send_header("Content-Length",str(len(b)));self.end_headers();self.wfile.write(b);return
  if not re.fullmatch(r"/(?:episode/[123]|live/[12])\.mp4",url.path):
   self.send_error(404);return
  n=len(data);start=0;end=n-1
  r=self.headers.get("Range")
  if r:
   m=re.fullmatch(r"bytes=(\d+)-(\d*)",r)
   if not m:self.send_error(416);return
   start=int(m[1]);end=min(n-1,int(m[2])) if m[2] else n-1
   if start>=n or end<start:self.send_error(416);return
   self.send_response(206);self.send_header("Content-Range",f"bytes {start}-{end}/{n}")
  else:self.send_response(200)
  self.send_header("Accept-Ranges","bytes");self.send_header("Content-Type","video/mp4");self.send_header("Content-Length",str(end-start+1));self.end_headers()
  try:self.wfile.write(data[start:end+1])
  except (BrokenPipeError,ConnectionResetError):pass
if __name__=="__main__":ThreadingHTTPServer(("127.0.0.1",18994),Handler).serve_forever()
