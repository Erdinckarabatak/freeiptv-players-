'use strict';
// A temporary, read-only receiver for the FreeIPTV pairing protocol.
// Keep device and vault secrets in this document's memory. No persistent account cache.
(()=>{
const apiKey='AIzaSyAeXh1HNorKh8QQosA2TnolDcfj5PJPpgM';
const endpoint='https://freeiptv-players-default-rtdb.firebaseio.com';
const {node,btn}=Menu4, ws=document.querySelector('main'),utf8=new TextEncoder();
const from64=t=>Uint8Array.from(atob(t),x=>x.charCodeAt(0)),hex=a=>Array.from(a,x=>x.toString(16).padStart(2,'0')).join('');
let session, timer, serverTimer, entries=[], data, selected, muted=false, progress=Object.create(null), stars=new Set(),player, hls, currentTab='home', serial=0;
const isId=t=>typeof t==='string'&&/^[A-Za-z0-9_-]{10,128}$/.test(t);
const check=v=>{if(!v)throw Error('Invalid response')};
const visit=path=>{location.replace('./index.html'+path)};
const goGuest=async()=>{await leave();visit('')};
function stop(){
 if(hls){hls.destroy();hls=null}
 if(player){player.pause();player.removeAttribute('src');player.load();player=null}
}
function panel(title,...elements){
 ws.classList.remove('live4');const box=node('section','login4');box.append(node('h1','',title),...elements);ws.replaceChildren(box)
}
function bar(...children){const box=node('div','bar4');box.append(...children);return box}
const note=t=>node('p','',t);
const exitBtn=()=>btn('Çıkış yap',goGuest);
async function exchange(url,method,body,keepalive=false){
 const r=await fetch(url,{method,body:body===undefined?undefined:JSON.stringify(body),headers:{'Content-Type':'application/json'},credentials:'omit',cache:'no-store',redirect:'error',referrerPolicy:'no-referrer',keepalive,signal:AbortSignal.timeout(14000)});
 if(!r.ok)throw Error(String(r.status));
 return r.json()
}
const auth=(name,args,keepalive)=>exchange('https://identitytoolkit.googleapis.com/v1/accounts:'+name+'?key='+encodeURIComponent(apiKey),'POST',args,keepalive);
const db=(s,path,method='GET',obj,keepalive=false)=>exchange(endpoint+'/'+path+'.json?auth='+encodeURIComponent(s.token),method,obj,keepalive);
async function cleanup(s){
 if(!s||!s.token)return;
 const results=[];
 if(s.nonce)results.push(db(s,'pair/'+s.nonce,'DELETE',undefined,true));
 if(s.owner)results.push(db(s,'links/'+s.owner+'/'+s.uid,'DELETE',undefined,true));
 await Promise.allSettled(results);
 await auth('delete',{idToken:s.token},true).catch(()=>{});
}
function leave(){
 clearTimeout(timer);clearTimeout(serverTimer);serial++;stop();
 const old=session;session=null;entries=[];data=null;selected=null;progress=Object.create(null);stars.clear();
 document.getElementById('profBadge').textContent='Misafir';ws.replaceChildren();
 return cleanup(old)
}
function closeWith(title){
 leave();panel(title,bar(btn('Yeni kod',begin,'pill4 action4'),btn('Geri dön',()=>visit(''))))
}
async function openBox(box,key,aad){
 check(typeof box==='string'&&box.length<=10485760&&key.length===32);
 const raw=from64(box);check(raw.length>=28);
 const aes=await crypto.subtle.importKey('raw',key,'AES-GCM',false,['decrypt']);
 return new Uint8Array(await crypto.subtle.decrypt({name:'AES-GCM',iv:raw.slice(0,12),additionalData:utf8.encode(aad)},aes,raw.slice(12)));
}
async function unpack(bytes){
 const start='FreeIPTV-Android-2\n';
 check(new TextDecoder().decode(bytes.slice(0,start.length))===start);
 const stream=new Blob([bytes.slice(start.length)]).stream().pipeThrough(new DecompressionStream('gzip')).getReader();
 const dec=new TextDecoder('utf-8',{fatal:true});let rem='',n=0,settings,cols,i=0,done=false;
 const tables=[[],[],[]];
 function parse(line){
   check(!done);
   if(!settings){settings=JSON.parse(line);return}
   if(i===3){check(line==='DONE');done=true;return}
   if(line==='END'){check(cols);cols=null;i++;return}
   const row=JSON.parse(line);check(Array.isArray(row)&&row.length>0&&row.length<65);
   if(!cols){check(row.every(name=>typeof name==='string'&&/^[a-zA-Z0-9_]+$/.test(name)));cols=row;return}
   check(row.length===cols.length&&tables[i].length<250000);
   const item=Object.create(null);cols.forEach((v,k)=>item[v]=row[k]);tables[i].push(item)
 }
 for(;;){
   const piece=await stream.read();
   if(piece.done)break;
   n+=piece.value.length;check(n<128*1024*1024);
   const lines=(rem+dec.decode(piece.value,{stream:true})).split('\n');rem=lines.pop();for(const line of lines)parse(line)
 }
 rem+=dec.decode();if(rem)parse(rem);check(done&&settings);
 return {settings,lists:tables[0],channels:tables[1],history:tables[2]}
}
async function poll(s){
 if(session!==s)return;
 if(Date.now()>s.expiry){closeWith('Kodun süresi doldu');return}
 try{
  const p=await db(s,'pair/'+s.nonce);
  if(session!==s)return;
  check(p?.device===s.uid);
  if(p.box){
   check(isId(p.owner));
   s.owner=p.owner;
   const permission=await db(s,'links/'+s.owner+'/'+s.uid);
   if(permission?.active===true){
     const secret=await openBox(p.box,s.key,'pair/'+s.nonce+'/'+s.uid+'/'+s.owner);
     const value=await db(s,'vaults/'+s.owner);
     if(!value){closeWith('Hesabında henüz eşitlenmiş bir liste yok.');return}
     check(value.v===1&&/^[0-9a-f-]{36}$/i.test(value.id));
     const plain=await openBox(value.box,secret,'freeiptv/1/'+s.owner+'/'+value.id.toLowerCase());
     const snapshot=await unpack(plain);
     if(session!==s)return;
     await db(s,'pair/'+s.nonce,'DELETE').catch(()=>{});
     if(session!==s)return;
     s.key.fill(0);s.nonce='';s.linked=true;data=snapshot;
     s.until=Date.now()+45*60*1000;
     verifyAccess(s);unlock();return
   }
  }
  timer=setTimeout(()=>poll(s),2600);
 }catch{if(session===s)closeWith('Eşleştirme tamamlanamadı. Yeni bir kod deneyin.')}
}
async function verifyAccess(s){
 if(session!==s)return;
 try{
  if(Date.now()>=s.until)throw Error('timeout');
  const status=await db(s,'links/'+s.owner+'/'+s.uid);
  if(session!==s)return;
  if(status?.active!==true)throw Error('revoked');
  serverTimer=setTimeout(()=>verifyAccess(s),30000)
 }catch{if(session===s)closeWith('Oturum kapatıldı.')}
}
async function begin(){
 const on=++serial;
 panel('QR ile giriş',note('Kişisel kod hazırlanıyor…'),btn('Geri dön',goGuest));
 try{
   check(window.isSecureContext&&crypto.subtle&&window.DecompressionStream&&window.top===window.self);
   const nonce=crypto.randomUUID(),key=crypto.getRandomValues(new Uint8Array(32));
   const r=await auth('signUp',{returnSecureToken:true});
   check(isId(r.localId)&&r.idToken);
   const s={uid:r.localId,token:r.idToken,nonce,key,expiry:Date.now()+300000};
   if(serial!==on){await cleanup(s);return}
   session=s;await db(s,'pair/'+nonce,'PUT',{device:s.uid,expires:s.expiry});
   if(session!==s)return;
   const qr=node('div');Menu4.code(qr,'freeiptv://pair#'+nonce+'.'+s.uid+'.'+hex(key));
   panel('QR ile giriş',note('Hesabının açık olduğu telefondan kodu tara. İki ekrandaki kod aynıysa telefondan onayla.'),qr,node('h2','gold4',nonce.slice(0,6).toUpperCase()),note('5 dakika geçerli. Bu ekranı paylaşma. Web oturumu geçicidir ve hesabındaki verileri değiştirmez.'),bar(btn('İptal',goGuest)));
   timer=setTimeout(()=>poll(s),1800)
 }catch{if(on===serial)closeWith('Kod oluşturulamadı. Bağlantını kontrol et.')}
}
async function validPin(value,pin){
 const p=pin.split(':');
 if(p.length===1)return hex(new Uint8Array(await crypto.subtle.digest('SHA-256',utf8.encode('freeiptv-players:'+value))))===pin;
 check(p.length===2||(p.length===3&&p[0]==='v2'));
 const k=await crypto.subtle.importKey('raw',utf8.encode(value),'PBKDF2',false,['deriveBits']);
 const v=await crypto.subtle.deriveBits({name:'PBKDF2',hash:p.length===3?'SHA-256':'SHA-1',salt:from64(p.at(-2)),iterations:p.length===3?120000:60000},k,256);
 return btoa(String.fromCharCode(...new Uint8Array(v)))===p.at(-1)
}
let attempts=0,pause=0;
function unlock(){
 stop();selected=null;entries=[];stars.clear();progress=Object.create(null);
 const p=data.settings,name=p.active_profile||p.saved_profiles?.[0]||'Misafir';
 const pins=JSON.parse(p.profile_pins||'{}'),pin=Object.hasOwn(pins,name)?pins[name]:p.pin_hash;
 if(!pin){loadView(name);return}
 const input=node('input','input4'),msg=note('Telefonundaki aktif profilin PIN kodunu gir.');
 input.type='password';input.placeholder='Profil PIN';input.inputMode='numeric';input.autocomplete='off';
 const submit=btn('Giriş',async()=>{
  const s=session;if(Date.now()<pause){msg.textContent='30 saniye bekle.';return}
  submit.disabled=true;
  try{
   const ok=await validPin(input.value,pin);input.value='';
   if(s!==session)return;
   if(ok){attempts=0;loadView(name)}
   else{attempts++;msg.textContent='PIN hatalı.';if(attempts>=5){attempts=0;pause=Date.now()+30000}}
  }catch{closeWith('Profil açılamadı.')}finally{submit.disabled=false}
 },'pill4 action4');
 panel('🔒 '+name,msg,input,bar(submit,exitBtn()))
}
function loadView(name){
 const p=data.settings,l=data.lists.find(x=>x.isActive===1)||data.lists[0];
 if(!l){closeWith('Önce telefonda liste ekleyip eşitle.');return}
 const hidden=new Set([...(p.hidden_groups||[]),...(p.locked_groups||[])]);
 const safe=url=>typeof url==='string'&&/^https?:\/\//i.test(url);
 entries=data.channels.filter(c=>c.playlistId===l.id&&safe(c.streamUrl)&&!hidden.has(c.kind+':'+c.groupName)&&!hidden.has(c.groupName)&&!hidden.has(c.kind.toLowerCase()+'|'+c.groupName)&&(!p.is_kids_profile||!/(18\+|\+18|xxx|porn|adult|erotik|yetişkin|yetiskin)/i.test(c.groupName+' '+c.name))).map(c=>({name:String(c.name),kind:c.kind,logo:safe(c.logoUrl)?c.logoUrl:'',group:String(c.groupName),url:c.streamUrl,sid:c.streamId,fav:c.isFavorite===1,date:Number(c.catalogTimeMs)||0}));
 stars=new Set(entries.filter(c=>c.fav).map(c=>c.url));
 if(p.history_on!==false)for(const row of data.history)if(!row.profile||row.profile===name)progress[row.streamUrl]=(row.positionMs||0)/1000;
 selected={name,l};data=null;document.getElementById('profBadge').textContent=String(name).slice(0,6);tab('home')
}
const sport=c=>c.kind==='LIVE'&&/bein|sport|spor|maç|nba|dazn|ufc|futbol|football/i.test(c.name+' '+c.group);
function toggle(){muted=!muted;Menu4.mute(muted);if(player)player.muted=muted}
function profile(){
 if(!selected){goGuest();return}
 stop();panel('👤 '+selected.name,note(selected.l.name),note('Bu sekmede telefonundaki aktif profil açık. Web’de yapılan değişiklikler cihazlarına yazılmaz.'),bar(btn('Geri',()=>tab('home')),exitBtn()))
}
function play(c){
 stop();ws.classList.remove('live4');const v=node('video');player=v;v.controls=true;v.playsInline=true;v.muted=muted;
 const box=node('div','player4'),err=note(''),nav=bar(btn('← Geri',()=>tab(currentTab)),node('b','',c.name),btn(stars.has(c.url)?'★':'☆',ev=>{if(stars.has(c.url))stars.delete(c.url);else stars.add(c.url);ev.currentTarget.textContent=stars.has(c.url)?'★':'☆'}));
 box.append(nav,v,err);
 if(c.kind==='LIVE'){const strip=bar();for(const d of entries.filter(d=>d.kind==='LIVE'&&d.group===c.group&&(currentTab!=='sports'||sport(d))&&(currentTab!=='fav'||stars.has(d.url))))strip.append(btn(d.name,()=>play(d),d===c?'pill4 blue4':'pill4'));box.append(strip)}
 ws.replaceChildren(box);
 if(!/^https:\/\//i.test(c.url)){err.textContent='Bu yayın için sağlayıcının HTTPS adresi gerekiyor.';return}
 const fails=()=>{err.textContent='Bu kaynak tarayıcıda oynatılamadı. Uygulamadan deneyebilirsin.'};
 v.addEventListener('error',fails);
 if(window.Hls?.isSupported()&&/\.m3u8(?:\?|$)/i.test(c.url)){
   hls=new Hls();hls.on(Hls.Events.ERROR,(_,d)=>{if(d.fatal)fails()});hls.loadSource(c.url);hls.attachMedia(v)
 }else v.src=c.url;
 if(c.kind!=='LIVE')v.addEventListener('loadedmetadata',()=>{if(progress[c.url]>5)v.currentTime=progress[c.url]},{once:true});
 v.ontimeupdate=()=>{if(c.kind!=='LIVE'&&player===v)progress[c.url]=v.currentTime};
 v.play().catch(()=>{});
}
async function epg(c,detail){
 const l=selected.l;
 if(l.type!=='XTREAM'||!/^https:\/\//i.test(l.url)||!c.sid){detail.textContent='Program bilgisi yok.';return}
 try{
  const link=new URL(l.url.replace(/\/$/,'')+'/player_api.php');
  link.search=new URLSearchParams({username:l.username,password:l.password,action:'get_short_epg',limit:'6',stream_id:c.sid});
  const r=await fetch(link,{credentials:'omit',redirect:'error',cache:'no-store',signal:AbortSignal.timeout(10000)});
  const events=(await r.json()).epg_listings||[];
  detail.textContent=events.map(v=>{let title=v.title;try{title=new TextDecoder('utf8',{fatal:true}).decode(from64(title))}catch{}return (v.start||'').slice(11,16)+' '+title}).join(' • ')||'Program bilgisi yok.'
 }catch{detail.textContent='Program bilgisine ulaşılamadı.'}
}
function tab(t){
 if(!selected){goGuest();return}
 if(t==='settings'){profile();return}
 if(t==='add'){stop();panel('Liste ekle',note('Bu oturumda telefonundaki liste açık. Yeni liste eklemek için telefonunu kullanabilir veya misafir olarak devam edebilirsin.'),bar(btn('Geri',()=>tab(currentTab)),btn('Çıkış yap ve devam et',goGuest)));return}
 stop();currentTab=t;Menu4.active(t);
 if(t==='home'){
   Menu4.home(ws,entries.slice().sort((a,b)=>b.date-a.date),progress,tab,play,{sport,fav:c=>stars.has(c.url),name:selected.l.name,end:bar(exitBtn())});return
 }
 const vod=t==='movies'||t==='series';
 const group=node('aside','qrcats4'),main=node('div','grid4'),input=node('input'),out=node('div',vod?'results4 cards4':'results4');
 const all=entries.filter(c=>t==='fav'?stars.has(c.url):t==='sports'?sport(c):t==='recent'?c.kind!=='LIVE'&&progress[c.url]>5:c.kind===(t==='movies'?'MOVIE':t==='series'?'SERIES':'LIVE'));
 let cat=null,order=0;
 function render(){
   out.replaceChildren();
   const matches=all.filter(c=>(!cat||c.group===cat)&&c.name.toLocaleLowerCase('tr').includes(input.value.toLocaleLowerCase('tr')));
   Menu4.ordered(matches,order);let offset=0;
   function append(){
    for(const c of matches.slice(offset,offset+80)){
     if(vod){out.append(Menu4.tile(c,play,false));continue}
     if(t!=='guide'){
       out.append(Menu4.channel(c,play,(ch,button)=>{
         if(stars.has(ch.url))stars.delete(ch.url);else stars.add(ch.url);
         button.textContent=stars.has(ch.url)?'★':'☆';button.setAttribute('aria-pressed',String(stars.has(ch.url)));if(t==='fav')render()
       },stars.has(c.url)));continue
     }
     const row=node('div','row4'),name=node('span'),detail=node('small','',c.group);
     name.append(node('b','',c.name),detail);row.append(name);
     if(t==='guide')row.append(btn('Programlar',()=>epg(c,detail)));
     row.append(btn('▶ İzle',()=>play(c),'pill4 blue4'));out.append(row)
    }
    offset+=80;
    if(matches.length>offset){const next=btn('Devamını göster',()=>{next.remove();append()});out.append(next)}
   }
   append();if(!matches.length)out.append(note('Bu seçimde içerik yok.'))
 }
 group.append(node('strong','','KATEGORİLER'));
 for(const g of [null,...new Set(all.map(c=>c.group))]){
   const b=btn(g||'Tümü',()=>{cat=g;input.value='';for(const x of group.querySelectorAll('button'))x.classList.toggle('gold4',x===b);render()},g?'pill4':'pill4 gold4');group.append(b)
 }
 input.type='search';input.placeholder=t==='movies'?'🔍 Film ara...':t==='series'?'🔍 Dizi ara...':'🔍 Kanal ara...';input.oninput=render;
 const sort=btn('⇅',()=>{order=(order+1)%4;sort.textContent=['⇅','A–Z','Z–A','Yeni'][order];render()});sort.setAttribute('aria-label','Sırala');
 const tools=node('div','tools4');tools.append(input,sort);main.append(tools,out);ws.replaceChildren(group,main);
 if(ws.classList.contains('live4')){
  const view=node('div','player-pane'),info=node('div','emptyLive4','📡 Canlı Yayın');
  info.append(note('Aşağıdan kategori ve kanal seçin'));view.append(info);ws.append(view)
 }
 render()
}
Menu4.mount(tab,toggle,profile);Menu4.active('');
window.addEventListener('pagehide',()=>{leave()});
window.addEventListener('pageshow',e=>{if(e.persisted)closeWith('Oturum kapatıldı.')});
document.addEventListener('visibilitychange',()=>{if(!document.hidden&&session?.linked){clearTimeout(serverTimer);verifyAccess(session)}});
begin();
})();
