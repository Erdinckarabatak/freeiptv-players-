import json,base64,gzip,hashlib,os
from pathlib import Path
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from cryptography.hazmat.primitives.kdf.hkdf import HKDF
from cryptography.hazmat.primitives.hashes import SHA256
def b(d):return base64.b64encode(d).decode()
salt=os.urandom(16)
pin=b(salt)+":"+b(hashlib.pbkdf2_hmac('sha1',b"2097",salt,60000,32))
prefs=dict(saved_profiles=['Deneme','Deneme 2'],active_profile='Deneme',profile_pins=json.dumps({'Deneme':pin}),hidden_groups=['LIVE:Gizli'],sub_color='YELLOW')
data=[prefs,["id","name","url","type","username","password","isActive"],[1,"Test","https://example.invalid","XTREAM","user+1","test&2",1],"END",["id","playlistId","kind","streamId","name","groupName","streamUrl","isFavorite"]]
for i in range(2200):data.append([i,1,"MOVIE",str(i),"Film "+os.urandom(24).hex(),"Filmler","https://example.invalid/movie/%d.mp4"%i,int(i==2)])
data+=["END",["channelId","profile","name","streamUrl","positionMs","durationMs","watchedAtMs"],[2,"Deneme","Test Film","https://example.invalid/movie/2.mp4",87000,760000,1797350000000],"END","DONE"]
msg=gzip.compress(('\n'.join(v if isinstance(v,str) else json.dumps(v) for v in data)+'\n').encode())
prefix=b'FreeIPTV-Android-1\n'
salt=os.urandom(16);salt2=os.urandom(32);nonce=os.urandom(7)
key=hashlib.pbkdf2_hmac('sha1',b"demo72",salt,210000,32)
aes=AESGCM(HKDF(algorithm=SHA256(),length=32,salt=salt2,info=prefix).derive(key))
result=prefix+salt+b'\x28'+salt2+nonce
i=0
while msg:
 n=65536-16-(40 if i==0 else 0)
 chunk,msg=msg[:n],msg[n:]
 result+=aes.encrypt(nonce+i.to_bytes(4,'big')+bytes([0 if msg else 1]),chunk,None)
 i+=1
Path("Tests/fixture.fiptv").write_bytes(result)
print(i,len(result))
