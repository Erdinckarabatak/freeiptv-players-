/* Local browser UI fixture. No account credentials or external requests. */
const puppeteer=require("puppeteer"),http=require("node:http"),path=require("node:path"),assert=require("node:assert/strict");
(async()=>{
 const server=http.createServer((req,res)=>{res.setHeader("content-type","text/html; charset=utf-8");res.end('<!doctype html><body><div><button onclick="exportBackup()">Yerel Yedek</button></div></body>');});
 await new Promise(resolve=>server.listen(0,"127.0.0.1",resolve));
 let browser;
 try{
  browser=await puppeteer.launch({headless:true,executablePath:process.env.QA_CHROME||"/Applications/Google Chrome.app/Contents/MacOS/Google Chrome",args:["--no-sandbox"]});
  const page=await browser.newPage();let errors=[];page.on("pageerror",e=>errors.push(e.message));page.on("dialog",d=>d.accept());
  await page.goto("http://127.0.0.1:"+server.address().port);
  await page.evaluate(()=>{
   window.profiles=[{id:"qa",name:"Misafir"}];window.activeProfile=profiles[0];
   const provider={name:"Test",type:"XTREAM",url:"https://example.invalid",user:"demo",pass:"qa"};
   const url="https://example.invalid/movie/demo/qa/42.mp4";
   window.state={playlists:[provider],activePlaylistName:"Test",favs:new Set([url]),hidden:new Set(),progress:{[url]:88},xtream:{b:provider.url,u:"demo",p:"qa"},channels:[{name:"Film",group:"Movies",kind:"MOVIE",sid:42,url}]};
   localStorage.setItem("fp_profiles",JSON.stringify(profiles));
   window.openIdb=()=>new Promise((resolve,reject)=>{const req=indexedDB.open("qa96",1);req.onupgradeneeded=()=>req.result.createObjectStore("store");req.onsuccess=()=>resolve(req.result);req.onerror=reject;});
   window.selectProfile=async id=>{activeProfile=profiles.find(p=>p.id===id);const pre="fp_"+id+"_";state.playlists=JSON.parse(localStorage.getItem(pre+"playlists")||"[]");state.activePlaylistName=localStorage.getItem(pre+"activePlaylistName");state.progress=JSON.parse(localStorage.getItem(pre+"progress")||"{}");state.favs=new Set(JSON.parse(localStorage.getItem(pre+"favs")||"[]"));state.hidden=new Set();state.xtream=JSON.parse(localStorage.getItem(pre+"xtream")||"null");const db=await openIdb();state.channels=await new Promise(resolve=>{const req=db.transaction("store").objectStore("store").get(pre+"channels");req.onsuccess=()=>resolve(req.result||[]);});db.close();};
   window.refreshCount=0;window.refreshActivePlaylist=()=>refreshCount++;
   window.renderWorkspace=()=>{};
   window.FreeIPTVCloudConfig={apiKey:"fixture",database:"https://demo-freeiptv.firebaseio.com/"};
  });
  const source=file=>path.resolve(__dirname,"../Web",file);
  await page.addScriptTag({path:source("PortableCloud.js")});
  await page.evaluate(()=>{
   let record={data:null,rev:"",tag:"null_etag"};
   FreeIPTVCloud.Wire=class {
    async login(){ }
    async fetch(){return record;}
    async revision(){return record.rev;}
    async push(data,tag){if(tag!==record.tag)throw Error("stale");record={data,rev:"fixture-rev",tag:"fixture-tag"};return {bytes:data.length,at:new Date()};}
    signOut(){}
   };
  });
  await page.addScriptTag({path:source("CloudPanel.js")});
  const waitStatus=needle=>page.waitForFunction(s=>document.querySelector("[data-cloud-status]")?.textContent.includes(s),{},needle);
  await page.click("[data-cloud-button]");
  await page.type("[data-cloud-mail]","test@example.net");await page.type("[data-cloud-password]","Test-password-only!");
  await page.click("[data-act=login]");await waitStatus("Giriş yapıldı.");
  await page.click("[data-act=backup]");await waitStatus("Şifreli yedek doğrulandı");
  await page.evaluate(()=>{state.progress[Object.keys(state.progress)[0]]=140;});
  await page.click("[data-act=restore]");await waitStatus("Kişisel kayıtlar geri yüklendi");
  assert.deepEqual(await page.evaluate(()=>Object.values(state.progress)),[88]);
  assert.equal(await page.evaluate(()=>refreshCount),1);
  await page.click("[data-act=undo]");await waitStatus("Önceki yerel kopya geri yüklendi");
  assert.deepEqual(await page.evaluate(()=>Object.values(state.progress)),[140]);
  assert.deepEqual(errors,[]);
  console.log("PASS browser fixture: login UI, backup, restore 88s, refresh callback, recovery 140s"); 
 } finally {await browser?.close();server.close();}
})().catch(e=>{console.error(e.message);process.exitCode=1;});
