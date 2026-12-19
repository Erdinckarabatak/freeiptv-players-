const assert=require("node:assert/strict");
const {fromWeb,toWeb,decode,encode}=require("../Web/PortableCloud.js");
(async()=>{
 const profiles=[{id:"a",name:"Test"},{id:"b",name:"Other"}],settings={fp_profiles:JSON.stringify(profiles)},catalogs={};
 const providers=[{name:"Lab",type:"XTREAM",url:"https://example.invalid",user:"test",pass:"secret"},{name:"Other List",type:"M3U",url:"https://example.invalid/list.m3u"}];
 for(const p of profiles){
  const k="fp_"+p.id+"_";settings[k+"playlists"]=JSON.stringify(providers);settings[k+"activePlaylistName"]="Lab";
  const row=(id,kind)=>({name:"Item "+id,group:"Lab",kind,sid:id,url:"https://example.invalid/"+kind.toLowerCase()+"/test/secret/"+id+".mp4",logo:"https://example.invalid/logo/"+id});
  catalogs[k+"channels"]=[row(1,"LIVE"),row(2,"MOVIE"),row(3,"MOVIE"),...Array.from({length:10000},(_,i)=>row(i+10,"MOVIE"))];
  settings[k+"favs"]=JSON.stringify([catalogs[k+"channels"][p.id==="a"?1:2].url]);
  settings[k+"progress"]=JSON.stringify({[catalogs[k+"channels"][2].url]:88,"https://example.invalid/series/test/secret/73.mp4":73});
 }
 const payload=await fromWeb({settings,active:"a",catalogs});
 const parsed=await decode(payload);
 assert.equal(parsed.tables[0].length,2);
 assert.equal(parsed.tables[1].length,3);
 assert.equal(parsed.tables[2].length,4);
 assert.equal(parsed.prefs.sync_rebuild_catalog,true);
 const web=await toWeb(payload);
 for(const p of JSON.parse(web.settings.fp_profiles)){
  const key="fp_"+p.id+"_";assert.equal(JSON.parse(web.settings[key+"playlists"])[0].pass,"secret");
  assert.deepEqual(Object.values(JSON.parse(web.settings[key+"progress"])).sort(),[73,88]);
  assert.equal(JSON.parse(web.settings[key+"favs"]).length,1);assert.equal(web.settings[key+"cloudNeedsRefresh"],"true");
 }
 // Guard against letting a web restore bypass an existing mobile PIN.
 const protectedBlob=await encode({...parsed.prefs,profile_pins:JSON.stringify({Test:"test-pin-hash"})},parsed.tables);
 await assert.rejects(()=>toWeb(protectedBlob),/PIN/);
 const kidsBlob=await encode({...parsed.prefs,is_kids_profile:true},parsed.tables);
 await assert.rejects(()=>toWeb(kidsBlob),/PIN/);
 console.log("PASS Web codec: 2 sources, 2 profiles, live & personal references, 88/73 positions, "+payload.length+" bytes; PIN rejection");
})().catch(e=>{console.error(e.message);process.exitCode=1;});
