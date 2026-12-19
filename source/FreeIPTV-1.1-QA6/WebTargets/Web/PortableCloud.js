/* FreeIPTV common wire codec for the Mac/Web/TV WebKit clients.
 * Staged implementation. No credentials, production configuration or telemetry.
 * Never route cloud requests through the provider/media proxy.
 */
(function(root) {
  "use strict";
  const te=new TextEncoder(),td=new TextDecoder("utf-8",{fatal:true});
  const MAGIC=te.encode("FreeIPTV-Android-2\n"),MAX=7864250, MAX_EXPANDED=420000000;
  const COLS=[
    ["id","name","type","url","username","password","macAddress","xmltvUrl","isActive","lastSyncMs","expiryDateMs","maxConnections"],
    ["id","playlistId","kind","streamId","name","searchName","groupName","streamUrl","logoUrl","epgId","isFavorite","hasArchive","archiveDays","rating","year","catalogTimeMs"],
    ["profile","streamUrl","channelId","name","kind","logoUrl","groupName","positionMs","durationMs","watchedAtMs"]
  ];
  function need(condition,msg="Geçersiz yedek. Mevcut kayıtlar korunuyor."){if(!condition)throw Error(msg);}
  function supported(){return !!(root.crypto && root.crypto.subtle && root.CompressionStream && root.DecompressionStream);}
  function str(x){return typeof x==="string"?x:"";}
  function json(x,def){return x==null?def:JSON.parse(x);}
  function http(x,empty=false){if(empty&&!x)return "";const u=new URL(x);need(["http:","https:"].includes(u.protocol)&&u.hostname,"Desteklenmeyen liste adresi.");return x;}
  function stream(x){const u=new URL(x);need(["http:","https:","rtsp:","rtmp:"].includes(u.protocol)&&u.hostname);return x;}
  function norm(x){return str(x).normalize("NFD").replace(/\p{Diacritic}/gu,"").toLowerCase().replace(/ı/g,"i");}
  function kind(x){const k=str(x).toUpperCase();need(["LIVE","MOVIE","SERIES"].includes(k));return k;}
  function sourceKey(p){return JSON.stringify([p.type,p.url,p.user,p.pass]);}
  const b64=arr=>{let s="";for(let i=0;i<arr.length;i+=16384)s+=String.fromCharCode(...arr.subarray(i,i+16384));return btoa(s);};
  const bytes=s=>Uint8Array.from(atob(s),c=>c.charCodeAt(0));
  const join=(a,b)=>{let v=new Uint8Array(a.length+b.length);v.set(a);v.set(b,a.length);return v;};
  async function compressed(input,mode,limit) {
    need(supported(),"Bu cihazın tarayıcısı güvenli bulut yedeklemeyi desteklemiyor.");
    const transform=mode==="gzip"?new CompressionStream("gzip"):new DecompressionStream("gzip");
    const reader=new Blob([input]).stream().pipeThrough(transform).getReader();
    let total=0,parts=[];
    try {
      while(true){const r=await reader.read();if(r.done)break;total+=r.value.length;need(total<=limit,"Yedek boyut sınırını aştı.");parts.push(r.value);}
    }catch(e){await reader.cancel().catch(()=>{});throw e;}
    return new Uint8Array(await new Blob(parts).arrayBuffer());
  }
  async function encode(prefs,tables) {
    const pieces=[JSON.stringify(prefs)+"\n"];
    for(let i=0;i<COLS.length;i++){pieces.push(JSON.stringify(COLS[i])+"\n");for(const row of tables[i])pieces.push(JSON.stringify(row)+"\n");pieces.push("END\n");}
    pieces.push("DONE\n");
    const raw=new Uint8Array(await new Blob(pieces).arrayBuffer());
    need(raw.length<=MAX_EXPANDED);return join(MAGIC,await compressed(raw,"gzip",MAX-MAGIC.length));
  }
  async function decode(data){
    need(data.length<=MAX&&MAGIC.every((x,i)=>x===data[i]));
    const lines=td.decode(await compressed(data.subarray(MAGIC.length),"gunzip",MAX_EXPANDED)).split("\n");
    const prefs=JSON.parse(lines.shift());need(prefs&&typeof prefs==="object"&&!Array.isArray(prefs));
    let pos=0,tables=[];
    for(const expected of COLS){
      const cols=JSON.parse(lines[pos++]);need(Array.isArray(cols)&&cols.length===expected.length&&new Set(cols).size===cols.length&&expected.every(k=>cols.includes(k)));
      const index=expected.map(k=>cols.indexOf(k)),rows=[];
      while(pos<lines.length&&lines[pos]!=="END"){
        const row=JSON.parse(lines[pos++]);need(Array.isArray(row)&&row.length===cols.length&&row.every(v=>typeof v==="string"||Number.isSafeInteger(v)));
        rows.push(index.map(i=>row[i]));
      }
      need(lines[pos++]==="END");
      tables.push(rows);
    }
    need(lines[pos++]==="DONE"&&lines[pos]===""&&pos===lines.length-1);
    return {prefs,tables};
  }
  async function identity(p,row) {
    const u=new URL(row[7]),path=p[2]==="M3U"||!row[3]?decodeURIComponent(u.pathname.split("/").pop()||""):row[2].toLowerCase()+row[3];
    const input=[row[6],row[4],row[9],u.hostname,path].join("\u001f");
    return Array.from(new Uint8Array(await crypto.subtle.digest("SHA-256",te.encode(input))).subarray(0,16),v=>v.toString(16).padStart(2,"0")).join("");
  }
  function profileNames(settings){
    const users=json(settings.fp_profiles,[]);
    need(Array.isArray(users)&&users.length>0&&users.length<=100);
    need(new Set(users.map(p=>p.id)).size===users.length&&new Set(users.map(p=>p.name)).size===users.length);
    need(users.every(p=>typeof p.id==="string"&&str(p.name).trim()&&p.name!=="Profil Ekle"));
    return users;
  }
  // Preserve all source definitions, live rows, favorites and history. Never
  // attach a catalog to a different provider by guessing a playlist index.
  async function fromWeb(obj,omitArtwork=false){
    need(obj&&obj.settings&&obj.catalogs);const s=obj.settings,users=profileNames(s);
    need(users.some(p=>p.id===obj.active));const sourceIds=new Map(),lists=[],channels=[],history=[],extras={},owners={},seen=new Map();
    const prior=json(s.fp_cloud_mobile_settings,{}),historyMeta=json(s.fp_cloud_history_meta,{});
    const oldExtras=json(prior.sync_profiles,{}),oldOwners=json(prior.profile_owners,{});
    let activeList=0;
    for(const profile of users){
      need(!profile.pin&&!profile.pinHash&&!profile.password&&!profile.kids,"PIN veya çocuk korumalı profili bu istemci henüz eşitleyemez.");
      const prefix="fp_"+profile.id+"_",rows=obj.catalogs[prefix+"channels"]||[];
      let saved=json(s[prefix+"playlists"],[]);
      need(Array.isArray(saved)&&Array.isArray(rows));
      if(!saved.length&&rows.length)saved=[{name:"Yerel liste",type:"M3U",url:"",user:"",pass:""}];
      const selected=s[prefix+"activePlaylistName"]||saved[0]?.name;
      const selectedMatches=saved.filter(p=>p.name===selected);
      need(!saved.length||selectedMatches.length===1,"Aktif liste belirlenemedi.");
      let list=0;
      for(const raw of saved){
        const p={name:str(raw.name),type:str(raw.type).toUpperCase(),url:str(raw.url),user:str(raw.user),pass:str(raw.pass)};
        need(p.name&&["M3U","XTREAM"].includes(p.type),"Bu kaynak türü Web uygulamasında desteklenmiyor.");
        http(p.url,p.type==="M3U");if(p.type==="XTREAM")need(p.user&&p.pass);
        const key=p.url?sourceKey(p):sourceKey(p)+profile.id;
        if(!sourceIds.has(key)){const id=lists.length+1;sourceIds.set(key,id);lists.push([id,p.name,p.type,p.url,p.user,p.pass,"","",0,0,0,0]);}
        if(raw===selectedMatches[0])list=sourceIds.get(key);
      }
      if(profile.id===obj.active)activeList=list;
      need(!rows.length||list>0);
      const stars=new Set(json(s[prefix+"favs"],[])),positions=json(s[prefix+"progress"],{});
      const starRefs=[],starIds=[], owner=oldOwners[profile.name]||profile.name;
      owners[profile.name]=owner;
      const byURL=new Map(),p=lists[list-1];
      for(const item of rows){
        const k=kind(item.kind),u=stream(item.url),name=str(item.name)||"Kanal",group=str(item.group)||"Genel";
        const personal=stars.has(u)||Number(positions[u])>0||!p[3]||k==="LIVE";
        if(!personal)continue;
        const key=JSON.stringify([list,k,u]);let row=seen.get(key);
        if(!row){
          let logo="";try{if(!omitArtwork&&item.logo)logo=http(new URL(item.logo,p[3]||u).href);}catch{}
          row=[channels.length+1,list,k,String(item.sid||""),name,norm(name),group,u,logo,str(item.epgId),0,0,0,"","",Math.max(0,Math.trunc(Number(item.added)||0))*1000];
          seen.set(key,row);channels.push(row);
        }
        if(profile.id===obj.active&&stars.has(u))row[10]=1;
        if(stars.has(u)){starRefs.push([list,k,u]);starIds.push(String(list)+"|"+await identity(p,row));}
        byURL.set(u,row);
      }
      for(const favorite of stars)need(byURL.has(favorite),"Favorilerden biri katalogda yok. Önce kayıtlı listeyi yenile; bulut kopyası değişmedi.");
      for(const [u,sec] of Object.entries(positions)){
        if(!Number.isFinite(sec)||sec<=0||sec>604800)continue;
        let row=byURL.get(u);
        // An episode may have its own URL. Keep it only when the source can
        // be verified against the exact saved Xtream subscription.
        if(!row&&p&&p[2]==="XTREAM"){
          const url=new URL(u),base=p[3].replace(/\/+$/,""),prefixes=["movie","series"].map(k=>[k,base+"/"+k+"/"+encodeURIComponent(p[4])+"/"+encodeURIComponent(p[5])+"/"]);
          const match=prefixes.find(([,prefix])=>u.startsWith(prefix)&&/^\d+\.[a-z0-9]+$/i.test(u.slice(prefix.length)));
          if(match)row=[0,list,match[0].toUpperCase(),"","", "",match[0]==="series"?"Diziler":"Filmler",url.href,""];
        }
        need(row,"İzleme konumunun sahibi doğrulanamadı. Bulut kopyası değişmedi.");
        const meta=historyMeta[profile.name]?.[u]||{};
        history.push([owner,u,row[0],str(meta.name)||row[4]||row[6],row[2],row[8],row[6],Math.trunc(sec*1000),Math.max(0,Math.trunc(Number(meta.durationMs)||0)),Math.max(0,Math.trunc(Number(meta.watchedAtMs)||Date.now()))]);
      }
      extras[profile.name]={...(oldExtras[profile.name]||{}),list,kids:!!profile.kids,hidden:json(s[prefix+"hidden"],[]),stars:starIds,starRefs};
    }
    need(lists.length<=100);
    for(const row of lists)row[8]=Number(row[0]===activeList);
    const active=users.find(p=>p.id===obj.active);
    const prefs={...prior,app_lang:prior.app_lang||"TR",active_profile:active.name,saved_profiles:users.map(p=>p.name),is_kids_profile:!!active.kids,profile_owners:JSON.stringify(owners),sync_profiles:JSON.stringify(extras),sync_rebuild_catalog:true};
    if(omitArtwork)prefs.sync_omit_artwork=true;else delete prefs.sync_omit_artwork;
    return encode(prefs,[lists,channels,history]);
  }
  async function toWeb(data) {
    const {prefs,tables}=await decode(data),[lists,channels,history]=tables;
    // These web clients have no compatible PIN or Stalker UI yet. Never bypass
    // a parental lock or replace an unsupported subscription with broken data.
    const pins=json(prefs.profile_pins,{}),extras=json(prefs.sync_profiles,{}),owners=json(prefs.profile_owners,{});
    need(!prefs.is_kids_profile&&!str(prefs.pin_hash)&&!Object.values(pins).some(Boolean)&&!(prefs.locked_groups||[]).length&&!Object.values(extras).some(x=>x.locked?.length||x.kids),"PIN veya kilitli profiller için mobil uygulamayı kullan. Mevcut kayıtlar değiştirilmedi.");
    need(lists.every(p=>["M3U","XTREAM"].includes(p[2])),"Bu IPTV kaynak türü henüz Web'de desteklenmiyor.");
    const names=prefs.saved_profiles||[prefs.active_profile||"Misafir"];
    need(Array.isArray(names)&&names.length>0&&names.length<=100&&new Set(names).size===names.length&&names.every(n=>typeof n==="string"&&n.trim()));
    const profiles=names.map((name,i)=>({id:"cloud"+i,name,kids:!!extras[name]?.kids}));
    if(!profiles.some(p=>p.name===prefs.active_profile))throw Error("Aktif profil bulunamadı.");
    const settings={fp_profiles:JSON.stringify(profiles),fp_cloud_mobile_settings:JSON.stringify(prefs)},catalogs={},used=new Set(),providers=[],historyMeta={};
    const ids=new Map(),rowsByList=new Map();
    for(const row of lists){
      need(Number.isSafeInteger(row[0])&&!ids.has(row[0]));http(row[3],row[2]==="M3U");if(row[2]==="XTREAM")need(row[4]&&row[5]);
      let name=str(row[1])||"IPTV",n=name,i=2;while(used.has(n))n=name+" ("+i++ +")";used.add(n);
      const p={name:n,type:row[2],url:row[3],user:row[4],pass:row[5]};ids.set(row[0],p);providers.push(p);
      rowsByList.set(row[0],[]);
    }
    const liveIds=new Set();
    for(const row of channels){
      need(ids.has(row[1])&&!liveIds.has(row[0]));liveIds.add(row[0]);kind(row[2]);stream(row[7]);
      let logo="";try{logo=http(row[8],true);}catch{}
      rowsByList.get(row[1]).push({name:str(row[4]),group:str(row[6]),url:row[7],logo,kind:row[2],sid:row[3],epgId:row[9],added:Math.trunc(row[15]/1000)});
    }
    for(const profile of profiles){
      const prefix="fp_"+profile.id+"_",e=extras[profile.name]||{},list=ids.has(Number(e.list))?Number(e.list):(lists.find(r=>r[8]===1)||lists[0]||[])[0],p=ids.get(list);
      settings[prefix+"playlists"]=JSON.stringify(providers);
      settings[prefix+"activePlaylistName"]=p?.name||"IPTV";
      settings[prefix+"xtream"]=JSON.stringify(p?.type==="XTREAM"?{b:p.url,u:encodeURIComponent(p.user),p:encodeURIComponent(p.pass)}:null);
      settings[prefix+"hidden"]=JSON.stringify(e.hidden||prefs.hidden_groups||[]);
      const favs=new Set(),refs=Array.isArray(e.starRefs)?e.starRefs:null,starKeys=new Set(Array.isArray(e.stars)?e.stars:[]);
      if(refs&&profile.name!==prefs.active_profile){for(const f of refs){if(Array.isArray(f)&&ids.has(Number(f[0])))favs.add(stream(f[2]));}}
      else {
        for(const r of channels){
          if(profile.name===prefs.active_profile||!starKeys.size){if(r[10])favs.add(r[7]);}
          else {const key=String(r[1])+"|"+await identity(lists.find(p=>p[0]===r[1]),r);if(starKeys.has(key))favs.add(r[7]);}
        }
      }
      settings[prefix+"favs"]=JSON.stringify([...favs]);
      const progress={},meta={};for(const h of history)if(h[0]===(owners[profile.name]||profile.name)&&h[7]>0){const u=stream(h[1]);progress[u]=h[7]/1000;meta[u]={position:progress[u],durationMs:h[8],watchedAtMs:h[9],name:h[3]};}
      historyMeta[profile.name]=meta;
      settings[prefix+"progress"]=JSON.stringify(progress);
      settings[prefix+"cloudNeedsRefresh"]=String(!!prefs.sync_rebuild_catalog&&!!p?.url);
      catalogs[prefix+"channels"]=rowsByList.get(list)||[];
    }
    const active=profiles.find(p=>p.name===prefs.active_profile).id;
    settings.fp_last_viewer=active;settings.fp_cloud_history_meta=JSON.stringify(historyMeta);
    return {settings,active,catalogs};
  }
  class Wire {
    constructor(apiKey,database){
      need(supported(),"Bu cihaz güvenli bulut yedeklemeyi desteklemiyor.");
      const u=new URL(database);need(u.protocol==="https:"&&/\.(?:firebaseio\.com|firebasedatabase\.app)$/.test(u.hostname)&&!u.search&&!u.hash&&u.pathname==="/");
      this.api=apiKey;this.database=u.origin;this.session=null;
    }
    async request(url,method="GET",body,etag){
      const headers={"Content-Type":"application/json"};
      if(etag!==undefined){headers["X-Firebase-ETag"]="true";if(etag)headers["if-match"]=etag;}
      const response=await fetch(url,{method,headers,body:body===undefined?undefined:JSON.stringify(body),cache:"no-store",redirect:"error",credentials:"omit"});
      if(response.status===412)throw Error("Bulut kopyası değişti. Tekrar kontrol et.");
      need(response.ok,"Hesap hizmeti isteği tamamlanamadı.");
      const text=await response.text();need(text.length<12*1024*1024);return [JSON.parse(text),response.headers.get("ETag")];
    }
    auth(action,body){return this.request("https://identitytoolkit.googleapis.com/v1/accounts:"+action+"?key="+encodeURIComponent(this.api),"POST",body);}
    async login(mail,password) {
      this.session=null;mail=mail.trim().toLowerCase();need(mail.includes("@")&&password.length>=10);
      const master=await crypto.subtle.importKey("raw",te.encode(password.normalize("NFC")),"PBKDF2",false,["deriveBits"]);
      const raw=await crypto.subtle.deriveBits({name:"PBKDF2",hash:"SHA-256",salt:te.encode("FreeIPTV/1/"+mail),iterations:600000},master,256);
      const hmac=await crypto.subtle.importKey("raw",raw,{name:"HMAC",hash:"SHA-256"},false,["sign"]);
      const branch=label=>crypto.subtle.sign("HMAC",hmac,te.encode(label));
      const proof=b64(new Uint8Array(await branch("firebase-login")));
      const key=await crypto.subtle.importKey("raw",await branch("device-vault"),"AES-GCM",false,["encrypt","decrypt"]);
      const [r]=await this.auth("signInWithPassword",{email:mail,password:proof,returnSecureToken:true});
      const [detail]=await this.auth("lookup",{idToken:r.idToken});
      const user=detail.users?.[0];need(user?.emailVerified===true&&user.localId===r.localId&&user.email.toLowerCase()===mail,"E-posta doğrulanmamış.");
      this.session={uid:r.localId,token:r.idToken,key,until:Date.now()+3000000};
    }
    url(){const s=this.session;need(s&&Date.now()<s.until,"Yeniden giriş yap.");return this.database+"/vaults/"+encodeURIComponent(s.uid)+".json?auth="+encodeURIComponent(s.token);}
    async revision(){const u=new URL(this.url());u.pathname=u.pathname.replace(/\.json$/, "/id.json");const [value]=await this.request(u.href);return value||"";}
    async fetch(){
      const [r,tag]=await this.request(this.url(),"GET",undefined,"");
      if(r===null)return {data:null,tag:tag||"null_etag",rev:""};
      need(tag&&r.v===1&&/^[a-f0-9-]{36}$/.test(r.id)&&typeof r.box==="string"&&r.box.length<=10485760);
      const raw=bytes(r.box);need(raw.length>=28);
      const data=await crypto.subtle.decrypt({name:"AES-GCM",iv:raw.subarray(0,12),additionalData:te.encode("freeiptv/1/"+this.session.uid+"/"+r.id)},this.session.key,raw.subarray(12));
      return {data:new Uint8Array(data),tag,rev:r.id};
    }
    async push(data,tag){
      need(data.length<=MAX&&tag);const id=crypto.randomUUID().toLowerCase(),iv=crypto.getRandomValues(new Uint8Array(12));
      const cipher=await crypto.subtle.encrypt({name:"AES-GCM",iv,additionalData:te.encode("freeiptv/1/"+this.session.uid+"/"+id)},this.session.key,data);
      const box=b64(join(iv,new Uint8Array(cipher)));need(box.length<=10485760);
      await this.request(this.url(),"PUT",{v:1,id,box},tag);
      const verified=await this.fetch();need(verified.rev===id,"Yedek doğrulanamadı.");
      return {bytes:box.length,at:new Date(),rev:id};
    }
    signOut(){this.session=null;}
  }
  const api={supported,fromWeb,toWeb,decode,encode,Wire};
  if(typeof module!=="undefined"&&module.exports)module.exports=api;else root.FreeIPTVCloud=api;
})(globalThis);
