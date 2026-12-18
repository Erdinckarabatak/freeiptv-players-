'use strict';
const Menu4=(()=>{
 const items=[['home','🏠','Ana Sayfa'],['live','📡','Canlı TV'],['guide','📅','Rehber'],['sports','⚽','Spor'],['movies','🎬','Filmler'],['series','🎞','Diziler'],['fav','★','Favori']];
 function node(tag,cls,txt,click){
    const e=document.createElement(tag);
    if(cls)e.className=cls;
    if(txt!==undefined)e.textContent=txt;
    if(click)e.addEventListener('click',click);
    return e;
 }
 function btn(label,click,cls='pill4'){return node('button',cls,label,click)}
 function mount(tab,volume,profile){
   const el=document.querySelector('.nf-topbar'),nav=node('nav','nf-nav'),acts=node('div','quick');
   nav.setAttribute('aria-label','Ana menü');
   el.replaceChildren(btn('✦ FreeIPTV',()=>tab('home'),'brand4'),nav,acts);
   for(const [id,icon,title] of items){
      const b=btn('',()=>tab(id),'nf-btn');
      b.id='nav_'+id;b.setAttribute('aria-label',title);
      const glyph=node('i','',icon);glyph.setAttribute('aria-hidden','true');b.append(glyph,node('span','',title));nav.append(b)
   }
   for(const [id,name,label,act] of [['btnGlobalMute','🔊','Ses',volume],['nav_add','＋','Ekle',()=>tab('add')],['user4','👤','Profil değiştir',profile],['nav_settings','⚙','Ayarlar',()=>tab('settings')]]){
      const b=btn(name,act,'nf-btn');b.title=label;b.id=id;b.setAttribute('aria-label',label);
      if(id==='user4'){const s=node('span','','Misafir');s.id='profBadge';b.append(s)}
      else if(id!=='nav_settings')b.append(node('span','long4',label));
      acts.append(b)
   }
   active('home');
 }
 function active(key){
   document.querySelectorAll('.nf-btn[id^="nav_"]').forEach(b=>{const sel=b.id==='nav_'+key;b.classList.toggle('active',sel); if(sel)b.setAttribute('aria-current','page');else b.removeAttribute('aria-current')});
   const ws=document.querySelector('.workspace');ws.classList.toggle('live4',['live','sports','fav'].includes(key));ws.dataset.tab=key
 }
 function mute(flag){
   const el=document.getElementById('btnGlobalMute');el.setAttribute('aria-pressed',String(flag));
   el.replaceChildren(flag?'🔇':'🔊',node('span','long4',flag?'Sessiz':'Ses'))
 }
 function pic(item){
    if(!/^https?:\/\//i.test(item.logo||''))return;
    const image=node('img');image.alt='';image.loading='lazy';image.referrerPolicy='no-referrer';image.src=item.logo;
    image.onerror=()=>image.remove();return image
 }
 function tile(item,open,pos){
    const t=btn('',()=>open(item),'tile4'+(pos?' resume4':'')),art=node('div','art4');
    art.append(pic(item)||node('span','',pos?'▶':item.kind==='SERIES'?'🎞':'🎬'));
    const desc=pos?'▶ '+Math.floor(pos/60)+':'+String(Math.floor(pos%60)).padStart(2,'0'):item.group;
    t.append(art,node('b','',item.name),node('small','',desc));return t;
 }
 function home(ws,rows,progress,tab,open,extras){
   const dash=node('div','dash4'),hero=node('section','hero4'),body=node('div');
   if(!rows.length&&extras.start)dash.append(extras.start);
   const first=rows.find(c=>c.kind==='SERIES')||rows.find(c=>c.kind==='MOVIE');
   const art=first&&pic(first);if(art)hero.append(art);
   const label=first?(first.kind==='SERIES'?'DİZİ':'FİLM')+' · '+first.group:'FREEIPTV PLAYERS';
   const actions=node('div','bar4');
   if(first)actions.append(btn(first.kind==='SERIES'?'▶ Sezonları Gör & İzle':'▶ Hemen İzle',()=>open(first),'pill4 action4'));
   actions.append(btn("📡 Canlı TV'ye Geç",()=>tab('live'),'pill4 blue4'),btn('⚽ Spor',()=>tab('sports')));
   body.append(node('small','','✦ ÖNE ÇIKAN · '+label),node('h1','',first?.name||extras.name||"FreeIPTV Players'a Hoş Geldin"),node('p','','Canlı TV, Spor, 4K Filmler ve Sezonlu Diziler — tek dokunuşla izlemeye başla.'),actions);
   hero.append(body);dash.append(hero);
   const groups=[['recent','▶ Kaldığın Yerden Devam Et',rows.filter(c=>c.kind!=='LIVE'&&progress[c.url]>5)],['series','Son Eklenen Diziler',rows.filter(c=>c.kind==='SERIES')],['movies','Son Eklenen Filmler',rows.filter(c=>c.kind==='MOVIE')],['sports','⚽ Canlı Maç & Spor Kanalları',rows.filter(extras.sport)],['live','Canlı TV',rows.filter(c=>c.kind==='LIVE')],['fav','Favoriler',rows.filter(extras.fav)]];
   for(const [id,title,list] of groups){
     if(!list.length&&id!=='recent')continue;
     const box=node('section'),head=node('h2',id==='recent'?'gold4':'',title),rail=node('div','rail4');
     head.append(btn('Tümünü Gör →',()=>tab(id),'link4'));box.append(head);
     if(!list.length)box.append(node('p','hint4','Yarım bıraktığın filmler ve bölümler burada görünür.'));
     else{for(const c of list.slice(0,24))rail.append(c.kind==='LIVE'?btn('📺 '+c.name,()=>open(c)):tile(c,open,id==='recent'&&progress[c.url]));box.append(rail)}
     dash.append(box);
   }
   if(extras.end)dash.append(extras.end);
   ws.replaceChildren(dash)
 }
 function code(container,link){
    const qr=qrcode(0,'M');qr.addData(link,'Byte');qr.make();
    const c=node('canvas'),ctx=c.getContext('2d'),n=qr.getModuleCount();
    c.width=c.height=(n+8)*6;ctx.fillStyle='white';ctx.fillRect(0,0,c.width,c.height);ctx.fillStyle='black';
    for(let y=0;y<n;y++)for(let x=0;x<n;x++)if(qr.isDark(y,x))ctx.fillRect((x+4)*6,(y+4)*6,6,6);
    c.setAttribute('aria-label','FreeIPTV QR');container.replaceChildren(c)
 }
 function badge(c){
    const title=String(c.name||'TV').trim(),label=title.split(/\s+/).map(w=>w[0]).join('').slice(0,2);
    const b=node('div','badge4',label.length<2?title.slice(0,2).toLocaleUpperCase('tr'):label.toLocaleUpperCase('tr'));
    const hue=Array.from(title).reduce((n,k)=>(n*31+k.codePointAt(0))%360,0);
    b.style.background='linear-gradient(135deg,hsl('+hue+' 78% 59%),hsl('+((hue+38)%360)+' 86% 47%))';
    if(/^https?:\/\//i.test(c.logo||'')){
      const img=node('img');img.loading='lazy';img.alt='';img.referrerPolicy='no-referrer';img.onerror=()=>img.remove();img.src=c.logo;b.append(img)
    }
    return b
 }
 function channel(c,open,star,fav){
    const row=node('div','station4'),hit=btn('',()=>open(c),'pick4'),label=node('span');
    label.append(node('b','',c.name),node('small','',c.group));hit.append(badge(c),label);
    const toggle=btn(fav?'★':'☆',ev=>{ev.stopPropagation();star(c,toggle)},'star4');
    toggle.setAttribute('aria-label','Favori '+c.name);toggle.setAttribute('aria-pressed',String(fav));row.append(hit,toggle);return row
 }
 function ordered(rows,mode){
   if(mode===1||mode===2)rows.sort((a,b)=>a.name.localeCompare(b.name,'tr',{numeric:true})*(mode===1?1:-1));
   if(mode===3)rows.sort((a,b)=>(Number(b.date||b.added)||0)-(Number(a.date||a.added)||0)||(Number(b.sid)||0)-(Number(a.sid)||0));
   return rows
 }
 return {node,btn,active,mount,home,code,mute,tile,channel,ordered}
})();
