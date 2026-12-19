"""Local-only, active-profile Mac/Web 1.2.4 plain backup -> Android 90/91 backup.
Never upload input/output. The files contain provider credentials; keep private.
Other Mac profiles, arbitrary unmatched episode history and Mac-only settings are not migrated.
"""
import argparse, gzip, io, json, os, pathlib, re, tempfile, time, urllib.parse
MAGIC=b'FreeIPTV-Web-2-Plain\n'
ANDROID=b'FreeIPTV-Android-2\n'
MAX=192*1024*1024
PLAYLIST=['id','name','type','url','username','password','macAddress','xmltvUrl','isActive','lastSyncMs','expiryDateMs','maxConnections']
CHANNEL=['id','playlistId','kind','streamId','name','searchName','groupName','streamUrl','logoUrl','epgId','isFavorite','hasArchive','archiveDays','rating','year','catalogTimeMs']
HISTORY=['profile','streamUrl','channelId','name','kind','logoUrl','groupName','positionMs','durationMs','watchedAtMs']
def valid_url(v):
    if not isinstance(v,str) or len(v)>8192: return False
    try:
        u=urllib.parse.urlsplit(v)
        return u.scheme in ('http','https') and bool(u.hostname)
    except ValueError: return False
def strval(v, default=''):
    return v if isinstance(v,str) else default
def fold(s):
    return s.lower().translate(str.maketrans('çğıîöşü','cgiiosu')).replace('i\u0307','i')
def get_setting(settings,prefix,key,default):
    try: return json.loads(settings[prefix+key])
    except KeyError: return default
def load(path):
    if path.stat().st_size>64*1024*1024: raise ValueError('file size')
    with path.open('rb') as f:
        if f.read(len(MAGIC))!=MAGIC: raise ValueError('only Mac/Web 2 plain export is supported')
        body=f.read()
    if body[:2]==b'\x1f\x8b':
        with gzip.GzipFile(fileobj=io.BytesIO(body)) as f: body=f.read(MAX+1)
    if len(body)>MAX: raise ValueError('expanded backup too large')
    return json.loads(body)
def convert(obj):
    settings=obj['settings'];profiles=json.loads(settings['fp_profiles']);active=obj['active']
    matches=[p for p in profiles if p['id']==active]
    if len(matches)!=1: raise ValueError('invalid active profile')
    p=matches[0];label=strval(p.get('name'),'Misafir').strip() or 'Misafir'
    if p.get('kids') or len(label)>60 or label.casefold() in ('kids','profil ekle'): raise ValueError('restricted profile; use adult profile explicitly')
    # Do not silently remove a protected profile's PIN or other viewers' boundaries.
    if any(p.get(k) for k in ('pin','pinHash','password','pinDigest')): raise ValueError('protected profile not supported')
    prefix='fp_'+str(active)+'_'
    providers=get_setting(settings,prefix,'playlists',[])
    if not providers:
        x=get_setting(settings,prefix,'xtream',None)
        if x: providers=[{'name':'IPTV','type':'XTREAM','url':x['b'],'user':urllib.parse.unquote(x['u']),'pass':urllib.parse.unquote(x['p'])}]
    if not providers or len(providers)>500: raise ValueError('no supported list sources')
    selected=settings.get(prefix+'activePlaylistName',providers[0].get('name'))
    pid=[i+1 for i,x in enumerate(providers) if x.get('name')==selected]
    if len(pid)!=1: raise ValueError('ambiguous active list')
    active_id=pid[0]; playlists=[]; source_keys=set()
    for i,x in enumerate(providers,1):
        typ=strval(x.get('type')).upper();url=strval(x.get('url'));name=strval(x.get('name')).strip()
        user=strval(x.get('user'));pw=strval(x.get('pass'))
        if typ not in ('M3U','XTREAM') or not valid_url(url) or not name or (typ=='XTREAM' and (not user or not pw)): raise ValueError('unsupported source')
        key=(typ,url,user)
        if key in source_keys: raise ValueError('duplicate source')
        source_keys.add(key)
        playlists.append([i,name,typ,url,user,pw,'','',int(i==active_id),0,0,0])
    raw=obj['catalogs'][prefix+'channels']
    if not isinstance(raw,list) or not raw or len(raw)>350000: raise ValueError('empty or oversized active list')
    favs=set(get_setting(settings,prefix,'favs',[]))
    progress=get_setting(settings,prefix,'progress',{})
    rows=[]; history=[];seen=set();urls=set();counts={'LIVE':0,'MOVIE':0,'SERIES':0}
    for item in raw:
        kind=strval(item.get('kind')).upper();url=strval(item.get('url'));name=strval(item.get('name')).strip()
        if kind not in counts or not valid_url(url) or not name: raise ValueError('unsupported channel row')
        key=(kind,url)
        if key in seen: continue
        seen.add(key);urls.add(url);counts[kind]+=1
        row_id=len(rows)+1
        logo=strval(item.get('logo'))
        if logo:
            logo=urllib.parse.urljoin(playlists[active_id-1][3],logo)
            if not valid_url(logo): logo=''
        sid=str(item.get('sid') or '')
        group=strval(item.get('group'),'').strip() or {'LIVE':'Canlı TV','MOVIE':'Filmler','SERIES':'Diziler'}[kind]
        added=item.get('added',0)
        stamp=int(added)*1000 if isinstance(added,(int,float)) and 0<added<4_102_444_800 else 0
        rows.append([row_id,active_id,kind,sid,name,fold(name),group,url,logo,strval(item.get('epgId')),int(url in favs),0,0,'','',stamp])
        sec=progress.get(url)
        if kind=='MOVIE' and isinstance(sec,(int,float)) and 0<sec<604800:
            history.append([label,url,row_id,name,kind,logo,group,int(sec*1000),0,int(time.time()*1000)])
    # Saved sources are all preserved; uncached sources are refreshed by Android.
    playlists[active_id-1][9]=int(time.time()*1000)
    prefs={'active_profile':label,'saved_profiles':[label],'app_lang':'TR','is_kids_profile':False,'sync_profiles':json.dumps({label:{'list':active_id}})}
    matched_positions={h[1] for h in history}
    stats={'lists':len(playlists),'cached_channels':len(rows),'by_kind':counts,'favorites':sum(r[10] for r in rows),'movie_positions':len(history),'unmatched_positive_positions':sum(isinstance(v,(int,float)) and v>0 and k not in matched_positions for k,v in progress.items()),'other_profiles_not_transferred':len(profiles)-1,'uncached_lists':len(playlists)-1}
    return prefs,[(PLAYLIST,playlists),(CHANNEL,rows),(HISTORY,history)],stats
def write(path,prefs,tables):
    if path.exists(): raise FileExistsError('refuse overwrite')
    with os.fdopen(os.open(path,os.O_CREAT|os.O_EXCL|os.O_WRONLY,0o600),'wb') as raw:
        raw.write(ANDROID)
        with gzip.GzipFile(fileobj=raw,mode='wb') as packed:
            def line(v): packed.write((json.dumps(v,ensure_ascii=False,separators=(',',':'))+'\n').encode())
            line(prefs)
            for cols,rows in tables:
                line(cols)
                for row in rows: line(row)
                packed.write(b'END\n')
            packed.write(b'DONE\n')
def test(fixture=None):
    p='u1';prefix='fp_u1_';x='http://127.0.0.1:18994'
    urls=[x+'/live/u/p/1.m3u8',x+'/movie/u/p/2.mp4',x+'/series/u/p/3.m3u8']
    settings={'fp_profiles':json.dumps([{'id':p,'name':'QA Mac'}]),prefix+'playlists':json.dumps([{'name':'QA','type':'XTREAM','url':x,'user':'u','pass':'p'},{'name':'Other','type':'M3U','url':x+'/list'}]),prefix+'activePlaylistName':'QA',prefix+'favs':json.dumps([urls[0]]),prefix+'progress':json.dumps({urls[1]:88,'http://127.0.0.1/episode/4':73})}
    obj={'settings':settings,'active':p,'catalogs':{prefix+'channels':[{'kind':k,'url':u,'name':'QA '+k,'sid':i+1,'logo':'/logo.png'} for i,(k,u) in enumerate(zip(('LIVE','MOVIE','SERIES'),urls))]}}
    prefs,tables,stats=convert(obj)
    assert stats['lists']==2 and stats['favorites']==1 and stats['movie_positions']==1 and stats['cached_channels']==3 and stats['unmatched_positive_positions']==1
    assert tables[2][1][0][7]==88000 and tables[1][1][0][8]==x+'/logo.png'
    with tempfile.TemporaryDirectory() as d:
        file=pathlib.Path(d)/'sample.fiptv';file.write_bytes(MAGIC+gzip.compress(json.dumps(obj).encode()));assert convert(load(file))[2]==stats
        out=pathlib.Path(d)/'android.fiptv';write(out,prefs,tables)
        assert out.stat().st_mode&0o777==0o600 and out.read_bytes().startswith(ANDROID)
        with gzip.GzipFile(fileobj=io.BytesIO(out.read_bytes()[len(ANDROID):])) as f: assert f.read().endswith(b'DONE\n')
    if fixture is not None: write(fixture,prefs,tables)
    return stats
def main():
    ar=argparse.ArgumentParser();ar.add_argument('--self-test',action='store_true');ar.add_argument('--fixture',type=pathlib.Path);ar.add_argument('input',nargs='?',type=pathlib.Path);ar.add_argument('output',nargs='?',type=pathlib.Path);a=ar.parse_args()
    try:
        if a.self_test: print('PASS',json.dumps(test(a.fixture)));return
        if a.input is None or a.output is None: raise ValueError('input/output required')
        prefs,tables,stats=convert(load(a.input));write(a.output,prefs,tables);print(json.dumps(stats))
    except Exception as e:
        # Do not emit raw data, file content, usernames, passwords or stream links.
        print('Conversion failed:',type(e).__name__);raise SystemExit(1)
if __name__=='__main__': main()
