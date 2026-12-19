/* Staged settings integration for existing Mac/Web/Smart TV applications.
 * Load after PortableCloud.js and the existing application script.
 * Supply a verified deployment configuration separately. Never use this file
 * as proof of a live deployment or supported physical television.
 */
(function(){
  "use strict";
  if(!window.FreeIPTVCloud)return;
  let wire=null,rev=null,busy=false,panel=null,last=null,baseline=null,automatic=false;
  function status(text){if(panel)panel.querySelector("[data-cloud-status]").textContent=text;}
  function playing(){return Array.from(document.querySelectorAll("video")).some(v=>!v.paused&&!v.ended);}
  function checkIdle(){if(playing())throw Error("Önce oynatmayı durdur.");}
  function controls(value){if(panel)for(const el of panel.querySelectorAll("button,input"))el.disabled=value;}
  async function work(f){if(busy)return;busy=true;controls(true);try{await f();}catch(e){status(e.message||"İşlem tamamlanamadı. Mevcut kayıtlar korundu.");}finally{busy=false;controls(false);}}
  function settingsCopy(){
    const settings={};for(const k of Object.keys(localStorage))if(k.startsWith("fp_"))settings[k]=localStorage.getItem(k);
    // The active player's current state is newer than asynchronous IndexedDB writes.
    settings.fp_profiles=JSON.stringify(profiles);
    const prefix="fp_"+activeProfile.id+"_";
    settings[prefix+"playlists"]=JSON.stringify(state.playlists);
    settings[prefix+"activePlaylistName"]=state.activePlaylistName;
    settings[prefix+"favs"]=JSON.stringify([...state.favs]);
    settings[prefix+"progress"]=JSON.stringify(state.progress);
    settings[prefix+"hidden"]=JSON.stringify([...state.hidden]);
    settings[prefix+"xtream"]=JSON.stringify(state.xtream);
    const meta=JSON.parse(settings.fp_cloud_history_meta||"{}");
    const next={};
    for(const profile of profiles){
      const prior=meta[profile.name]||{},positions=JSON.parse(settings["fp_"+profile.id+"_progress"]||"{}"),records={};
      for(const [url,position] of Object.entries(positions)){
        const prev=prior[url]||{};
        if(Number.isFinite(position)&&position>0)records[url]={...prev,position,watchedAtMs:prev.position===position&&prev.watchedAtMs?prev.watchedAtMs:Date.now()};
      }
      next[profile.name]=records;
    }
    settings.fp_cloud_history_meta=JSON.stringify(next);
    localStorage.setItem("fp_cloud_history_meta",settings.fp_cloud_history_meta);
    return settings;
  }
  async function collect(){
    const settings=settingsCopy(),catalogs={},db=await openIdb();
    try{
      for(const profile of profiles){
        const key="fp_"+profile.id+"_channels";
        if(profile.id===activeProfile.id){catalogs[key]=state.channels.slice();continue;}
        catalogs[key]=await new Promise((resolve,reject)=>{const r=db.transaction("store").objectStore("store").get(key);r.onsuccess=()=>resolve(r.result||[]);r.onerror=()=>reject(Error("Kayıtlar okunamadı."));});
      }
    }finally{db.close();}
    return {settings,active:activeProfile.id,catalogs};
  }
  // Restore only validated cloud objects, retaining an independent local
  // recovery point before replacing settings or catalog data.
  async function replace(next){
    checkIdle();const old=await collect(),db=await openIdb();
    const before=old.settings,after=next.settings;const beforeKeys=Object.keys(before);
    try{
      await new Promise((resolve,reject)=>{
        const tx=db.transaction("store","readwrite");tx.oncomplete=resolve;tx.onabort=()=>reject(Error("Cihaz kurtarma kopyası oluşturulamadı."));
        tx.objectStore("store").put(old,"freeiptv-cloud-recovery");
      });
      // Avoid replacing the live app while storage is being updated.
      for(const k of beforeKeys)if(!(k in after))localStorage.removeItem(k);
      for(const [k,v] of Object.entries(after))localStorage.setItem(k,v);
      await new Promise((resolve,reject)=>{
        const tx=db.transaction("store","readwrite"),store=tx.objectStore("store");tx.oncomplete=resolve;tx.onabort=()=>reject(Error("Katalog kaydedilemedi."));
        for(const [k,v] of Object.entries(next.catalogs))store.put(v,k);
      });
    }catch(e){
      for(const k of Object.keys(after))if(!(k in before))localStorage.removeItem(k);
      for(const [k,v] of Object.entries(before))localStorage.setItem(k,v);
      throw e;
    }finally{db.close();}
    profiles=JSON.parse(after.fp_profiles);await selectProfile(next.active);
    const prefix="fp_"+next.active+"_";
    if(after[prefix+"cloudNeedsRefresh"]==="true")refreshActivePlaylist();else renderWorkspace();
  }
  async function login(){
    const email=panel.querySelector("[data-cloud-mail]").value,password=panel.querySelector("[data-cloud-password]").value;
    panel.querySelector("[data-cloud-password]").value="";
    const cfg=window.FreeIPTVCloudConfig;
    if(!cfg||!cfg.apiKey||!cfg.database)throw Error("Bulut hizmeti henüz bu platform için yapılandırılmadı.");
    const w=new FreeIPTVCloud.Wire(cfg.apiKey,cfg.database);
    await w.login(email,password);const row=await w.fetch();wire=w;rev=row.rev;baseline=null;automatic=false;
    status(row.data?"Giriş yapıldı. Bulutta kayıt var.":"Giriş yapıldı. Henüz bulut yedeği yok.");
  }
  async function localData(){
    const local=await collect();
    try{return await FreeIPTVCloud.fromWeb(local);}catch(e){if(!String(e.message).includes("boyut"))throw e;return FreeIPTVCloud.fromWeb(local,true);}
  }
  async function fingerprint(data){return Array.from(new Uint8Array(await crypto.subtle.digest("SHA-256",data)),x=>x.toString(16).padStart(2,"0")).join("");}
  function stopAutomatic(message){
    automatic=false;const c=panel?.querySelector("[data-cloud-auto]");if(c)c.checked=false;
    status(message);
  }
  async function sync(){
    checkIdle();if(!wire||baseline===null)throw Error("Önce bir yedek al veya buluttan geri yükle.");
    const data=await localData(),hash=await fingerprint(data),remote=await wire.revision();
    if(remote!==rev){
      if(hash!==baseline){stopAutomatic("İki cihazda da değişiklik var. Hangi kopyanın korunacağını seç.");return;}
      // Fetch and validate first, then check again that local state did not
      // change during the network request.
      const row=await wire.fetch();
      if(!row.data || await fingerprint(await localData())!==baseline){stopAutomatic("Bulut veya cihaz değişti. Manuel geri yükleme gerekiyor.");return;}
      const next=await FreeIPTVCloud.toWeb(row.data);
      checkIdle();await replace(next);rev=row.rev;baseline=await fingerprint(await localData());
      status("Bulut kopyası eşitlendi.");return;
    }
    if(hash!==baseline){
      const row=await wire.fetch();
      if(row.rev!==rev){stopAutomatic("Bulut başka cihazda değişti. Manuel seçim gerekiyor.");return;}
      checkIdle();
      const result=await wire.push(data,row.tag);rev=result.rev||(await wire.fetch()).rev;baseline=hash;
      status("Otomatik yedek doğrulandı · "+Math.ceil(result.bytes/1024)+" KB");
    }
  }
  async function backup(){
    checkIdle();if(!wire)throw Error("Önce aynı FreeIPTV hesabına giriş yap.");
    const row=await wire.fetch();
    if(row.data&&!confirm(row.rev!==rev?"Bulut başka cihazda değişti. Bu cihazın kopyasıyla değiştirmek istiyor musun?":"Buluttaki mevcut yedek bu cihazın kopyasıyla güncellensin mi?"))return;
    const bytes=await localData();
    checkIdle();const result=await wire.push(bytes,row.tag),verified=await wire.fetch();rev=verified.rev;last=result;baseline=await fingerprint(bytes);
    status("Şifreli yedek doğrulandı · "+Math.ceil(result.bytes/1024)+" KB · "+result.at.toLocaleString());
  }
  async function restore(){
    checkIdle();if(!wire)throw Error("Önce aynı FreeIPTV hesabına giriş yap.");
    const row=await wire.fetch();if(!row.data)throw Error("Bulut yedeği bulunamadı.");
    const next=await FreeIPTVCloud.toWeb(row.data);
    if(!confirm("Bulut bu cihazdaki listeleri ve geçmişi değiştirecek. Önce yerel kurtarma kopyası alınacak. Devam edilsin mi?"))return;
    await replace(next);rev=row.rev;baseline=await fingerprint(await localData());status("Kişisel kayıtlar geri yüklendi. Listeler sunucudan yenileniyor.");
  }
  async function undo(){
    checkIdle();const db=await openIdb();let old;
    try{old=await new Promise((resolve,reject)=>{const r=db.transaction("store").objectStore("store").get("freeiptv-cloud-recovery");r.onsuccess=()=>resolve(r.result);r.onerror=reject;});}finally{db.close();}
    if(!old)throw Error("Yerel kurtarma kopyası bulunamadı.");
    if(!confirm("Önceki cihaz kopyası geri yüklensin mi? Bulut değişmeyecek."))return;
    await replace(old);baseline=null;stopAutomatic("Önceki yerel kopya geri yüklendi. Bulut değişmedi.");
  }
  function openPanel(){
    if(panel){panel.showModal();return;}
    panel=document.createElement("dialog");panel.className="modal";
    panel.innerHTML='<h3>FreeIPTV hesabı / Bulut yedeği</h3><p>IPTV girişleri, canlı liste, favoriler ve izleme konumları kaydedilir. Film ve diziler sunucudan yenilenir.</p><input class="input" data-cloud-mail type="email" autocomplete="username" placeholder="E-posta"><input class="input" data-cloud-password type="password" autocomplete="current-password" placeholder="FreeIPTV parolası"><div data-cloud-status role="status" aria-live="polite"></div><div style="display:flex;gap:8px;flex-wrap:wrap"><button class="glass-btn gold" data-act="login">Giriş yap</button><button class="glass-btn" data-act="backup">Şimdi yedekle</button><button class="glass-btn" data-act="restore">Buluttan geri yükle</button><button class="glass-btn" data-act="sync">Şimdi eşitle</button><label><input type="checkbox" data-cloud-auto> Otomatik eşitle</label><button class="glass-btn" data-act="undo">Önceki cihaz kopyası</button><button class="glass-btn" data-act="logout">Çıkış yap</button><button class="glass-btn" data-act="close">Kapat</button></div>';
    panel.addEventListener("click",e=>{const act=e.target.dataset.act;if(!act)return;
      if(act==="close"){panel.close();return;}if(act==="logout"){wire?.signOut();wire=null;rev=null;baseline=null;stopAutomatic("Çıkış yapıldı.");return;}
      const fn={login,backup,restore,undo,sync}[act];if(fn)work(fn);
    });
    panel.querySelector("[data-cloud-auto]").onchange=e=>{if(e.target.checked&&(!wire||baseline===null)){e.target.checked=false;status("Önce bir yedek al veya geri yükle.");return;}automatic=e.target.checked;};
    panel.addEventListener("close",()=>{panel.querySelector("[data-cloud-password]").value="";});
    panel.addEventListener("cancel",e=>{if(busy)e.preventDefault();});
    document.body.append(panel);panel.showModal();
  }
  function addSettingsButton(){
    const anchor=document.querySelector('#workspace button[onclick="exportBackup()"], #workspace button[onclick*="manualBackup"]') || [...document.querySelectorAll('button[onclick="exportBackup()"]')].find(b=>b.getClientRects().length);
    if(!anchor||anchor.parentElement.querySelector("[data-cloud-button]"))return;
    const button=document.createElement("button");button.className="glass-btn gold";button.textContent="FreeIPTV hesabı · Bulut yedeği";button.dataset.cloudButton="1";button.onclick=openPanel;
    anchor.after(button);
  }
  setInterval(()=>{if(automatic&&wire&&baseline!==null&&!busy&&!playing()&&!document.hidden)work(sync);},60000);
  new MutationObserver(addSettingsButton).observe(document.body,{childList:true,subtree:true});
  addSettingsButton();
})();
