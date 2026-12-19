// Loopback-only interoperability test; never contacts production.
const {Wire,fromWeb,toWeb}=require("../Web/PortableCloud.js");
const assert=require("node:assert/strict"),fs=require("node:fs");
const mailFile=__dirname+"/lab-web-mail.txt",pw="QA.WebOnly+96!";
class LabWire extends Wire {
 constructor(){super("demo-key","https://demo-freeiptv.firebaseio.com/");}
 async request(url,...args){const u=new URL(url);let lab;
  if(u.hostname==="identitytoolkit.googleapis.com")lab="http://127.0.0.1:19099/identitytoolkit.googleapis.com"+u.pathname+u.search;
  else if(u.hostname==="demo-freeiptv.firebaseio.com"){u.searchParams.set("ns","demo-freeiptv-default-rtdb");lab="http://127.0.0.1:19000"+u.pathname+u.search;}
  else throw Error("Non-loopback request rejected");
  return super.request(lab,...args);
 }
}
async function proof(mail){const enc=new TextEncoder(),key=await crypto.subtle.importKey("raw",enc.encode(pw),"PBKDF2",false,["deriveBits"]);
 const data=await crypto.subtle.deriveBits({name:"PBKDF2",hash:"SHA-256",salt:enc.encode("FreeIPTV/1/"+mail),iterations:600000},key,256);
 const h=await crypto.subtle.importKey("raw",data,{name:"HMAC",hash:"SHA-256"},false,["sign"]);
 return Buffer.from(await crypto.subtle.sign("HMAC",h,enc.encode("firebase-login"))).toString("base64");}
(async()=>{
 const w=new LabWire();
 if(process.argv.includes("receive")){
  await w.login(fs.readFileSync(mailFile,"utf8"),pw);const row=await w.fetch(),web=await toWeb(row.data);
  const p=JSON.parse(web.settings.fp_profiles)[0],prefix="fp_"+p.id+"_";
  assert.deepEqual(Object.values(JSON.parse(web.settings[prefix+"progress"])),[140]);
  console.log("PASS Apple -> encrypted cloud -> Web: 140 seconds");return;
 }
 const mail="web-qa96-"+crypto.randomUUID()+"@example.net";
 const [auth]=await w.auth("signUp",{email:mail,password:await proof(mail),returnSecureToken:true});
 await w.auth("sendOobCode",{requestType:"VERIFY_EMAIL",idToken:auth.idToken});
 const codes=await (await fetch("http://127.0.0.1:19099/emulator/v1/projects/demo-freeiptv/oobCodes")).json();
 const code=codes.oobCodes.filter(x=>x.email===mail).at(-1).oobCode;await w.auth("update",{oobCode:code});
 await w.login(mail,pw);const first=await w.fetch();assert.equal(first.data,null);
 const prefix="fp_qa_",url="https://example.invalid/movie/demo/qa/42.mp4";
 const settings={fp_profiles:JSON.stringify([{id:"qa",name:"Misafir"}]),[prefix+"playlists"]:JSON.stringify([{name:"QA",type:"XTREAM",url:"https://example.invalid",user:"demo",pass:"qa"}]),[prefix+"activePlaylistName"]:"QA",[prefix+"favs"]:JSON.stringify([url]),[prefix+"progress"]:JSON.stringify({[url]:88})};
 const catalogs={[prefix+"channels"]:[{name:"QA Film",group:"Movies",kind:"MOVIE",sid:42,url}]};
 const data=await fromWeb({settings,active:"qa",catalogs});await w.push(data,first.tag);
 await assert.rejects(()=>w.push(data,first.tag),/değişti/);
 fs.writeFileSync(mailFile,mail,{mode:0o600});
 console.log("PASS web verified email, AES-GCM cloud roundtrip, stale update rejection");
})().catch(e=>{console.error("FAIL",e.message);process.exitCode=1;});
