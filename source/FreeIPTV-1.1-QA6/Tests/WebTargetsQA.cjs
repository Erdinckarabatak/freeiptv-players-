/* Smoke test the staged real HTML clients in a disposable Chromium context.
 * This does not certify WKWebView, Tizen devices, or production cloud access.
 */
const puppeteer=require("puppeteer"),fs=require("node:fs"),path=require("node:path"),http=require("node:http");
const base=path.resolve(__dirname,"../WebTargets");
(async()=>{
 const server=http.createServer((req,res)=>{
  const file=path.resolve(base,"."+decodeURIComponent(new URL(req.url,"http://localhost").pathname));
  if(!file.startsWith(base+path.sep)||!fs.existsSync(file)||!fs.statSync(file).isFile()){res.writeHead(404);res.end();return;}
  res.setHeader("content-type",file.endsWith(".html")?"text/html; charset=utf-8":file.endsWith(".js")?"text/javascript":"application/octet-stream");fs.createReadStream(file).pipe(res);
 });
 await new Promise(r=>server.listen(0,"127.0.0.1",r));
 let browser;
 try {
  browser=await puppeteer.launch({headless:true,executablePath:process.env.QA_CHROME||"/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"});
  const origin="http://127.0.0.1:"+server.address().port;
  for(const client of ["Mac","Web","Samsung"]){
   const ctx=await browser.createBrowserContext(),page=await ctx.newPage();
   await page.setRequestInterception(true);page.on("request",r=>r.url().startsWith(origin+"/")||r.url().startsWith("data:")?r.continue():r.abort());
   await page.goto(origin+"/"+client+"/index.html",{waitUntil:"domcontentloaded"});
   await page.waitForFunction(()=>typeof setTab==="function"&&!!window.FreeIPTVCloud);
   await page.evaluate(()=>{const screen=document.getElementById("profileScreen");if(screen)screen.classList.add("hidden");setTab("settings");});
   await page.waitForSelector("[data-cloud-button]",{visible:true});await page.click("[data-cloud-button]");
   await page.waitForSelector("dialog[open] [data-act=login]",{visible:true});
   await page.click("[data-act=login]");
   await page.waitForFunction(()=>document.querySelector("[data-cloud-status]").textContent.includes("yapılandırılmadı"));
   console.log("PASS staged "+client+" HTML settings, cloud dialog, safe disabled production config");
   await ctx.close();
  }
 }finally{await browser?.close();server.close();}
})().catch(e=>{console.error(e.message);process.exitCode=1;});
