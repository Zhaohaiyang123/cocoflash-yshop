async page => {
 const base=process.env.STAFF_FIXTURE_BASE || 'http://127.0.0.1:5517', root='/admin-api/order/cocoflash/', menu=[{id:7,parentId:0,name:'商城',path:'/ops',visible:true,children:[{id:8,parentId:7,name:'订单查询',path:'desk',component:'mall/order/cocoflash/desk/index',componentName:'CocoflashTransactionDesk',visible:true,keepAlive:true}]}]
 const parcel=(no,boxes)=>({parcelId:no,trackingNo:no,carrier:'样本快递',dispatchedAt:1700000000000,pickedUpAt:null,signedAt:null,lines:[{lineId:no,erpSkuId:'SAMPLE',boxes,lot:null}]})
 const shipment=no=>({orderNo:no,orderedBoxes:3,shippedBoxes:3,outstandingBoxes:0,packages:[parcel('WAY-1',1),parcel('WAY-2',2)],incompleteReason:null})
 const row=no=>({orderNo:no,state:'PAID_WAIT_WAREHOUSE',role:'RETAIL',totalFen:300,originalRead:'COMPLETE',supplierRead:'UNKNOWN',merchantRead:'UNKNOWN',refundRead:'UNKNOWN',shipment:shipment(no),lines:[]})
 let mode='forbidden',release,started;const calls=[],errors=[]
 const wait=(p,label)=>{let timer;return Promise.race([p,new Promise((_,reject)=>{timer=setTimeout(()=>reject(Error(label)),15000)})]).finally(()=>clearTimeout(timer))}
 page.on('pageerror',e=>errors.push(e.message))
 await page.route('**/*',async route=>{const q=route.request(),u=new URL(q.url()),p=u.pathname;if(u.origin!==base)return route.abort();if(!p.startsWith('/admin-api/'))return route.continue();calls.push({path:p,headers:q.headers(),params:Object.fromEntries(u.searchParams)});const ok=data=>route.fulfill({json:{code:0,data}})
  if(p.endsWith('/get-permission-info'))return ok({permissions:['order:store-order:query'],menus:menu,roles:['staff'],user:{id:1,nickname:'员工',avatar:''}})
  if(p.endsWith('/dict-data/simple-list'))return ok([])
  if(p===root+'desk/orders')return ok({items:[row('A'),row('B')],total:2})
  if(p===root+'desk/operations/exceptions'||p===root+'desk/audit')return ok([])
  if(p===root+'shipment'){
   if(mode==='network')return route.abort('failed')
   if(mode==='delayed'){started();await new Promise(r=>release=r);return route.fulfill({json:{code:403,msg:'PRIVATE OLD ERROR'}})}
   if(mode==='forbidden')return route.fulfill({json:{code:403,msg:'PRIVATE RAW ERROR'}})
   return route.fulfill({json:{code:500,msg:'PRIVATE RAW ERROR'}})
  }
  return ok([])
 })
 await page.addInitScript(()=>{const now=Date.now();localStorage.setItem('ACCESS_TOKEN',JSON.stringify({c:now,e:now+600000,v:JSON.stringify('fixture-token')}))})
 const check=(v,m)=>{if(!v)throw Error(m)}, drawer=page.locator('.el-drawer:visible'), globals=page.locator('.el-notification:visible, .el-message:visible')
 const open=async no=>{await page.getByRole('row').filter({hasText:no}).getByRole('button',{name:'查看原单'}).click();await drawer.getByText(no,{exact:true}).waitFor({timeout:15000})}
 const close=async()=>{await drawer.locator('.el-drawer__close-btn').click();await drawer.waitFor({state:'hidden',timeout:15000})}
 const refresh=()=>drawer.getByRole('button',{name:'刷新本单包裹'}).click()
 await page.goto(base+'/ops/desk');await page.getByText('A',{exact:true}).waitFor({timeout:55000});await open('A')
 await refresh();await drawer.getByText(/当前账号没有包裹查询权限/).waitFor();await drawer.getByText(/以下为之前的信息/).waitFor();await drawer.getByText(/WAY-2/).waitFor()
 check(!(await drawer.innerText()).includes('PRIVATE RAW ERROR'),'raw supplier text must not appear');check(await globals.count()===0,'403 must stay local')
 mode='network';await refresh();await drawer.getByText(/网络连接失败/).waitFor();await drawer.getByText(/WAY-1/).waitFor();check(await globals.count()===0,'network failure must stay local')
 mode='unavailable';await refresh();await drawer.getByText(/包裹服务暂时不可用/).waitFor();await drawer.getByText(/WAY-2/).waitFor();check(await globals.count()===0,'service failure must stay local')
 mode='delayed';let ready=new Promise(r=>started=r);await refresh();await wait(ready,'delayed request did not start');await close();await open('B')
 const old=page.waitForResponse(r=>new URL(r.url()).pathname===root+'shipment',{timeout:15000});release();const response=await wait(old,'delayed response missing');await wait(response.finished(),'delayed body missing');await page.evaluate(()=>new Promise(r=>requestAnimationFrame(()=>requestAnimationFrame(r))))
 check(!(await drawer.innerText()).includes('包裹查询权限'),'late 403 must not appear on B');check(await globals.count()===0,'late 403 must not notify globally');await close()
 mode='delayed';ready=new Promise(r=>started=r);await open('A');await refresh();await wait(ready,'same-order delayed request did not start');await close();await open('A')
 const same=page.waitForResponse(r=>new URL(r.url()).pathname===root+'shipment',{timeout:15000});release();const sameResponse=await wait(same,'same-order response missing');await wait(sameResponse.finished(),'same-order body missing');await page.evaluate(()=>new Promise(r=>requestAnimationFrame(()=>requestAnimationFrame(r))))
 check(!(await drawer.innerText()).includes('包裹查询权限'),'old same-order 403 must not appear after reopening');await drawer.getByText(/WAY-2/).waitFor()
 check(calls.filter(x=>x.path===root+'shipment').every(x=>!Object.keys(x.headers).some(k=>/staffdeskinline/i.test(k))&&!Object.keys(x.params).some(k=>/staffdeskinline/i.test(k))),'local metadata must not be sent on wire');check(errors.length===0,'uncaught page errors: '+errors.join(','))
 return {checks:['403 local','network local','service unavailable','old parcels retained','switched order','same order reopened','no metadata on wire'],passed:7,total:7}
}
