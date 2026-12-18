async page => {
 const base=process.env.STAFF_FIXTURE_BASE || 'http://127.0.0.1:5517', root='/admin-api/order/cocoflash/', product='/admin-api/product/cocoflash/'
 const leaf=(id,name,path,component)=>({id,parentId:7,name,path,component,componentName:'Fixture'+id,visible:true,keepAlive:true})
 const menus=[{id:7,parentId:0,name:'商城',path:'/ops',visible:true,children:[leaf(8,'订单查询','desk','mall/order/cocoflash/desk/index'),leaf(9,'商品管理','product','mall/product/storeProduct/index')]}]
 const row=no=>({orderNo:no,state:'WAIT_PAY',role:'RETAIL',totalFen:100,originalRead:'COMPLETE',supplierRead:'UNKNOWN',merchantRead:'UNKNOWN',refundRead:'UNKNOWN',shipment:null,lines:[]})
 const issue={orderNo:'A',state:'OPEN',kind:'HANDOFF',issueKey:'I',reason:'请核实',nextAction:'请处理'}, calls=[], errors=[]
 let delayPath='', delayNext=false, ready, release, started, outcome='business',permissions=['order:store-order:query','cocoflash:ledger:recover','shop:store-product:query','shop:store-product:create']
 const deferred=()=>{delayNext=true;ready=new Promise(r=>started=r)}
 const bounded=(p,label)=>{let timer;return Promise.race([p,new Promise((_,reject)=>{timer=setTimeout(()=>reject(Error(label)),15000)})]).finally(()=>clearTimeout(timer))}
 page.on('pageerror',e=>errors.push(e.message))
 await page.route('**/*',async route=>{const q=route.request(),u=new URL(q.url()),p=u.pathname;if(u.origin!==base)return route.abort();if(!p.startsWith('/admin-api/'))return route.continue();calls.push({p,method:q.method(),query:Object.fromEntries(u.searchParams),headers:q.headers(),body:q.postDataJSON()});const send=x=>route.fulfill({json:x}),ok=x=>send({code:0,data:x})
  if(p.endsWith('/get-permission-info'))return ok({permissions,menus,roles:['staff'],user:{id:1,nickname:'员工',avatar:''}})
  if(p.endsWith('/dict-data/simple-list'))return ok([])
  if(p===root+'desk/orders')return ok({items:[row('A'),row('B')],total:2})
  if(p===root+'desk/operations/exceptions')return ok([issue])
  if(p===product+'page')return ok({list:[],total:0})
  if(p===product+'categories')return ok([])
  if(p===product+'sync-status')return ok({source:'local-synthetic',scope:'fixture',lastSuccess:null,lastAttempt:null})
  if(p===product+'sync')return send({code:500,msg:'普通页面错误'})
  if(p===delayPath && delayNext){delayNext=false;started();await new Promise(r=>release=r);if(outcome==='network')return route.abort('failed');if(outcome==='auth')return send({code:401,msg:'expired'});return send(p.endsWith('/search')?{code:500,msg:'fixture failure'}:{code:400,msg:p.endsWith('/audit')?'订单不存在':p.endsWith('/retry')?'原单补查正在进行':'待办不存在或已关闭'})}
  if(p===root+'desk/audit')return ok([])
  if(p===root+'desk/search')return ok([row(u.searchParams.get('value'))])
  if(p===root+'desk/retry')return ok({state:'WAIT_PAY',reason:'本单成功'})
  if(p===root+'desk/exceptions/assign')return ok({})
  return ok([])
 })
 await page.addInitScript(()=>{const now=Date.now();localStorage.setItem('ACCESS_TOKEN',JSON.stringify({c:now,e:now+600000,v:JSON.stringify('fixture-token')}))})
 const check=(v,m)=>{if(!v)throw Error(m)}, drawer=page.locator('.el-drawer:visible'), orderRow=no=>page.getByRole('row').filter({hasText:no}), globals=page.locator('.el-notification:visible, .el-message:visible')
 const open=async no=>{await orderRow(no).getByRole('button',{name:'查看原单'}).click();await drawer.getByText(no,{exact:true}).waitFor({timeout:15000})}
 const close=async()=>{await drawer.locator('.el-drawer__close-btn').click();await drawer.waitFor({state:'hidden',timeout:15000})}
 const settle=async p=>{const r=await bounded(p,'late reply missing');await bounded(r.finished(),'late reply body missing');await page.evaluate(()=>new Promise(r=>requestAnimationFrame(()=>requestAnimationFrame(r))))}
 const late=async(path,trigger)=>{delayPath=root+'desk/'+path;outcome='business';deferred();await trigger();await bounded(ready,'request not started');if(await drawer.count())await close();await open('B');const reply=page.waitForResponse(r=>new URL(r.url()).pathname===delayPath,{timeout:15000});release();await settle(reply);check(await globals.count()===0,'late '+path+' must not notify globally');check(!(await drawer.innerText()).includes('A 的'),'late '+path+' must not paint B');delayPath='';await close()}
 await page.goto(base+'/ops/desk');await page.getByText('B',{exact:true}).waitFor({timeout:55000})
 await late('audit',async()=>{await open('A')})
 await late('search',async()=>{await orderRow('A').getByRole('button',{name:'查看',exact:true}).click()})
 await late('retry',async()=>{await open('A');await drawer.getByPlaceholder('填写处理原因（必填）').fill('测试');await drawer.getByRole('button',{name:'重新核实原单'}).click()})
 await late('exceptions/assign',async()=>{await orderRow('A').getByRole('button',{name:'查看',exact:true}).click();await drawer.getByText('A',{exact:true}).waitFor();await drawer.getByPlaceholder('填写处理原因（必填）').fill('测试');await drawer.getByRole('button',{name:'由我处理此差异'}).click()})
 // Reopening the same original establishes a new context too.
 delayPath=root+'desk/audit';outcome='business';deferred();await open('A');await bounded(ready,'old same-order audit not started');await close();await open('A');
 const oldSame=page.waitForResponse(r=>new URL(r.url()).pathname===delayPath,{timeout:15000});release();await settle(oldSame);check(!(await drawer.innerText()).includes('订单不存在'),'old same-order error must not enter the new drawer');check(await globals.count()===0,'old same-order error must not notify globally');delayPath='';await close()
 // Current failures are still actionable and stay in the owning drawer.
 delayPath=root+'desk/audit';deferred();await open('A');await bounded(ready,'current audit not started');const currentAudit=page.waitForResponse(r=>new URL(r.url()).pathname===delayPath,{timeout:15000});release();await settle(currentAudit);await drawer.getByText('订单不存在',{exact:true}).waitFor();check(await globals.count()===0,'current error must stay local');delayPath=''
 await drawer.getByPlaceholder('填写处理原因（必填）').fill('测试');delayPath=root+'desk/retry';outcome='network';deferred();await drawer.getByRole('button',{name:'重新核实原单'}).click();await bounded(ready,'network request not started');release();await drawer.getByText('网络连接失败，请检查网络后重试。').waitFor();check(await globals.count()===0,'current network error must stay local');delayPath='';outcome='business';const beforeSuccess=calls.filter(x=>x.p===root+'desk/retry').length;await drawer.getByRole('button',{name:'重新核实原单'}).click();await drawer.getByText(/本单成功/).waitFor();check(calls.filter(x=>x.p===root+'desk/retry').length===beforeSuccess+1,'current retry must post once');await close()
 // Non-desk pages preserve their global error feedback.
 await page.getByRole('menuitem',{name:'商品管理',exact:true}).click();await page.getByRole('button',{name:'同步商品',exact:true}).click();await page.locator('.el-message:visible').waitFor();
 const deskCalls=calls.filter(x=>x.p.startsWith(root));check(deskCalls.every(x=>!Object.keys(x.headers).some(k=>/staffdeskinline/i.test(k)) && !Object.keys(x.query).some(k=>/staffdeskinline/i.test(k))),'local feedback metadata leaked into the request');check(errors.length===0,'page errors: '+errors.join(','))
 return {checks:['stale audit','stale search','stale retry','stale assignment','same-order reopen','current business','current network','same-order success','ordinary notification','no marker on wire'],passed:10,total:10}
}
