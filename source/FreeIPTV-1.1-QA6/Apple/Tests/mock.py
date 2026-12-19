from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer
from urllib.parse import urlparse,parse_qs
import subprocess as sp, threading,base64,json,gzip
class Mock(BaseHTTPRequestHandler):
 def log_message(self,*a):pass
 def do_GET(self):
  u=urlparse(self.path);q=parse_qs(u.query);action=q.get("action",[""])[0]
  status=200
  if u.path=="/player_api.php":
   if q.get("username")!=["user+1"] or q.get("password")!=["demo&/+="]:
    status=403;d={}
   else:
    d={"":{"user_info":{"auth":1,"max_connections":5}},"get_live_categories":[{"category_id":1,"category_name":"Spor"}],"get_live_streams":[{"stream_id":n,"category_id":1,"name":"Kanal "+str(n)} for n in [1,2]],"get_vod_categories":[{"category_id":2,"category_name":"Drama"}],"get_vod_streams":[{"stream_id":3,"name":"Film","category_id":2}],"get_series_categories":[],"get_series":[{"series_id":4,"name":"Dizi"}],"get_vod_info":{"info":{"plot":"Synopsis"}},"get_series_info":{"episodes":{"1":[{"id":5,"episode_num":1},{"id":6,"episode_num":2}],"2":[{"id":7,"episode_num":1}]}},"get_short_epg":{"epg_listings":[{"title":base64.b64encode(b"Ekran").decode(),"start_timestamp":"111000","stop_timestamp":"112000"}]}}[action]
  elif u.path=="/portal.php":
   d={"js":{"token":"token"}} if action=="handshake" else {"js":{"data":[{"name":"MyTV","cmd":"ffmpeg http://example.invalid/live","id":"45"}]}} if self.headers.get('Authorization')=='Bearer token' else {}
  elif u.path=="/guide.xml.gz":d=gzip.compress(b'<tv><programme channel="c1" start="20261218060000 -0500" stop="20261218070000 -0500"><title>News</title></programme></tv>')
  elif u.path=="/list.m3u":d=b'#EXTM3U\n#EXTINF:-1 group-title="Spor",Spor\ntest.ts\n#EXTINF:-1 group-title="Film",Film\nfilm.mp4\n'
  elif u.path.endswith(".ts"):d=(b'G'+b'0'*187)*1000
  elif u.path=="/master.m3u8":d=b'#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=200000\nindex.m3u8\n'
  elif u.path=="/index.m3u8":d=b'#EXTM3U\n#EXTINF:5,\na.ts\n#EXTINF:5,\nb.ts\n#EXT-X-ENDLIST\n'
  else:status=404;d=b''
  if not isinstance(d,bytes):d=json.dumps(d).encode()
  self.send_response(status);self.send_header("Content-Length",str(len(d)));self.end_headers();self.wfile.write(d)
server=ThreadingHTTPServer(("127.0.0.1",0),Mock)
threading.Thread(target=server.serve_forever,daemon=True).start()
try:sp.run(["output/integration","http://127.0.0.1:%d"%server.server_port],check=True)
finally:server.shutdown()
