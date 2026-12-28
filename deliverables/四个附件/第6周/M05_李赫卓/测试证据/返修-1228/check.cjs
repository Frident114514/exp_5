const {chromium}=require('playwright'), http=require('http'),fs=require('fs'),path=require('path'),assert=require('assert/strict'),crypto=require('crypto')
process.chdir(__dirname)
const server=http.createServer((req,res)=>{
 if(req.url.startsWith('/api/')){
 const r=http.request({host:'127.0.0.1',port:18165,path:req.url,method:req.method,headers:req.headers},up=>{res.writeHead(up.statusCode,up.headers);up.pipe(res)})
 r.on('error',()=>{res.writeHead(502);res.end()});req.pipe(r);return}
 const f=path.resolve(process.argv.includes('--candidate')?'fixed':'h5',req.url.split('?')[0].replace(/^\/ui-preview\//,'')||'index.html')
 if(!f.startsWith(path.resolve(process.argv.includes('--candidate')?'fixed':'h5')+path.sep)||!fs.existsSync(f)||!fs.statSync(f).isFile()){res.writeHead(404);res.end();return}
 res.setHeader('Content-Type',({'.js':'application/javascript','.css':'text/css','.html':'text/html;charset=utf-8','.png':'image/png','.jpg':'image/jpeg','.svg':'image/svg+xml'})[path.extname(f)]||'application/octet-stream');fs.createReadStream(f).pipe(res)
})
const trace={commit:process.env.SOURCE_COMMIT||'dcfaa4d',candidate:process.argv.includes('--candidate'),time:new Date(),actions:[],http:[]}
let step='setup',b,p,folder
const log=x=>{console.log(step,x);trace.actions.push({step,...x})}
;(async()=>{
 await new Promise(r=>server.listen(18166,'127.0.0.1',r))
 b=await chromium.launch({channel:'msedge',headless:true});trace.browser=b.version()
 p=await b.newPage({viewport:{width:390,height:844},isMobile:true,hasTouch:true,deviceScaleFactor:2,locale:'zh-CN'})
 const account='m05w6'+Date.now().toString().slice(-6),password='Aa1'+crypto.randomBytes(7).toString('hex')
 const reg=await p.request.post('http://127.0.0.1:18165/api/v1/auth/register',{data:{account,password,nickname:'湖畔拾光'}})
 const s=await reg.json(); log({register:reg.status(),code:s.code,user:s.data?.id});assert.equal(s.code,'OK')
 folder='capture'+s.data.id;fs.mkdirSync(folder,{recursive:true})
 const loc=x=>p.locator(x).last(),t=x=>p.getByText(x,{exact:true}).last(),wait=ms=>p.waitForTimeout(ms),tap=async x=>{await t(x).click();await wait(350)}
 const cap=async(name)=>{await wait(350);await p.screenshot({path:folder+'/'+name+'.png'});log({screen:name,url:p.url().split('#')[1]})}
 const has=async x=>{await t(x).waitFor({state:'visible',timeout:5000})}
 p.setDefaultTimeout(6000)
 let created=0,gate=false,hold,block=false,wrong=false
 p.on('request',r=>{if(r.method()==='POST'&&r.url().endsWith('/posts'))created++})
 p.on('response',async r=>{
 const url=new URL(r.url());if(!url.pathname.startsWith('/api/'))return
 const req=r.request(),a={step,path:url.pathname+url.search,method:req.method(),status:r.status()};trace.http.push(a)
 try{const e=await r.json(),d=e.data;a.code=e.code
 if(url.pathname.endsWith('/posts')&&a.method==='POST'){const x=req.postDataJSON();a.request={textLength:Array.from(x.text).length,text:x.text.length<40?x.text:undefined,mediaIds:x.mediaIds,tags:x.tags,kind:x.kind,hasKey:!!x.clientRequestId};a.result=d}
 if(url.pathname.endsWith('/media'))a.result={mediaId:d.mediaId,type:d.type,url:d.url,size:d.size}
 if(url.pathname.endsWith('/me/posts'))a.result={total:d?.total,ids:d?.items?.map(o=>o.id)}
 }catch{} })
 await p.route('**/api/v1/**',async route=>{
 const req=route.request()
 if(gate&&req.url().endsWith('/media')&&req.method()==='POST'){
 log({injection:'hold then abort upload'});if(hold)await hold;return route.abort('failed')}
 if(block&&req.url().includes('/users/me/posts')){log({injection:'abort own list'});return route.abort('failed')}
 return route.continue()})
 step='BB-M05-01'
 await p.goto('http://127.0.0.1:18166/ui-preview/#/');await wait(1300);await tap('发布');await has('账号登录');await cap('01-login')
 await loc('input').count();await p.locator('input:visible').nth(0).fill(account);await p.locator('input:visible').nth(1).fill(password);await loc('.app-button').click()
 await has('动态正文');await wait(1900);await cap('01-back');assert(p.url().endsWith('pages/publish/index'))
 const fill=async x=>{await loc('.post-input textarea').fill(x);await wait(200)},send=async()=>{await loc('.primary-button').click();await wait(450)}
 for(const [num,x,m] of [['05','   ','文字和媒体至少保留一项'],['06','春'.repeat(10001),'正文最多 10000 个字符，当前 10001 个']]){
 step='BB-M05-'+num;await fill(x);await send();await has(m);assert.equal(created,0);log({hint:m,posts:created});await cap('02-'+num)}
 for(const [num,x] of [['02','  春  '],['03','春'.repeat(10000)]]){
 step='BB-M05-'+num;await fill(x);await send();await has('发布成功');log({input:x.length,posts:created});await cap('02-ok'+num);await tap('继续发布')}
 step='BB-M05-07'
 await fill('雨后，湖边的树有了倒影。')
 let release;gate=true;hold=new Promise(r=>release=r)
 const file=p.waitForEvent('filechooser');await tap('添加图片');await (await file).setFiles('src/miniapp/src/static/campus/lake.jpg')
 await wait(350);await send();await has('媒体正在上传，请稍候再发布');assert.equal(created,2);log({posts:created});await cap('03-wait');release();hold=null
 step='BB-M05-08';await loc('.media-item__mask--failed').waitFor({timeout:12000});await send();await has('有媒体上传失败，请点击重试或删除后再发布');assert.equal(created,2);log({posts:created});await cap('03-error')
 step='BB-M05-04';gate=false;await loc('.media-item__mask--failed').click();await loc('.media-item__mask').waitFor({state:'hidden'});await wait(400);const hints=await p.locator('.field-error:visible').allTextContents()
 const kept=await loc('.post-input textarea').inputValue()
 log({hint:hints,text:kept,posts:created,oldHintCleared:hints.length===0});await cap('03-retry')
 assert.equal(kept,'雨后，湖边的树有了倒影。');assert.equal(created,2)
 if(trace.candidate)assert.deepEqual(hints,[])
 await send();await has('发布成功');assert.equal(created,3);await cap('04-created')
 step='BB-M05-09';block=true;await tap('查看我的动态');await has('列表加载失败');await cap('04-error');block=false;await tap('重新加载');await has('雨后，湖边的树有了倒影。');await cap('04-list');assert.equal(created,3);log({posts:created})
 step='BB-M05-10';await p.reload();await has('雨后，湖边的树有了倒影。');await cap('04-reload');await tap('返回个人主页');await wait(650);log({page:p.url().split('#')[1]});await cap('04-profile')
 assert(p.url().includes('pages/profile/index'))
 const posts=trace.http.filter(x=>x.method==='POST'&&x.path==='/api/v1/posts')
 const media=trace.http.find(x=>x.path==='/api/v1/media'&&x.result)
 assert.equal(posts.length,3);assert.equal(posts[1].request.textLength,10000)
 assert.deepEqual(posts[2].request.mediaIds,[media.result.mediaId]);assert.equal(posts[2].request.text,kept)
 const lists=trace.http.filter(x=>x.result?.ids)
 assert.equal(lists.length,2);for(const l of lists)assert.deepEqual(l.result.ids,posts.map(x=>x.result.id).reverse())
 trace.complete=true
})().catch(async e=>{console.error(step,e.message.slice(0,380));if(p){console.log(p.url(),(await p.locator('body').innerText()).slice(-450));await p.screenshot({path:'debug.png'})}process.exitCode=1}).finally(async()=>{if(b)await b.close();server.close();if(folder)fs.writeFileSync(folder+'/web.json',JSON.stringify(trace,null,2))})
