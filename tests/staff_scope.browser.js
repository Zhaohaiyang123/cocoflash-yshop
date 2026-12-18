async page => {
 const base=process.env.STAFF_FIXTURE_BASE || 'http://127.0.0.1:5517', prefix='/admin-api/order/cocoflash/desk/';
 const menu=[{id:7,parentId:0,name:'商城',path:'/ops',visible:true,children:[{id:8,parentId:7,name:'订单查询',path:'desk',component:'mall/order/cocoflash/desk/index',componentName:'CocoflashTransactionDesk',visible:true,keepAlive:true}]}];
 const row=no=>({orderNo:no,state:'PAID_WAIT_WAREHOUSE',role:'RETAIL',totalFen:100,originalRead:'COMPLETE',supplierRead:'UNKNOWN',merchantRead:'UNKNOWN',refundRead:'UNKNOWN',shipment:null,lines:[]});
 const issue={orderNo:'Q-SPLIT',state:'OPEN',kind:'HANDOFF',issueKey:'ISSUE-A',reason:'待处理',nextAction:'请核实'};
 let auditDelay=false, searchDelay=false, retryDelay=false, retryFailure=false, assignDelay=false, auditRelease, searchRelease, retryRelease, assignRelease, auditStarted, searchStarted, retryStarted, assignStarted;
 let auditReady=new Promise(r=>auditStarted=r), searchReady=new Promise(r=>searchStarted=r), retryReady=new Promise(r=>retryStarted=r), assignReady=new Promise(r=>assignStarted=r); const requests=[],errors=[];
 const wait=(promise,label)=>{let timer;return Promise.race([promise,new Promise((_,reject)=>{timer=setTimeout(()=>reject(Error(label)),12000)})]).finally(()=>clearTimeout(timer))};
 page.on('pageerror',e=>errors.push(e.message));
 await page.route('**/*',async route=>{const q=route.request(),u=new URL(q.url()),p=u.pathname;if(u.origin!==base)return route.abort();if(!p.startsWith('/admin-api/'))return route.continue();requests.push({path:p,method:q.method(),params:Object.fromEntries(u.searchParams),body:q.postDataJSON()});const ok=data=>route.fulfill({json:{code:0,data}});
  if(p.endsWith('/get-permission-info'))return ok({permissions:['order:store-order:query','cocoflash:ledger:recover'],menus:menu,roles:['staff'],user:{id:1,nickname:'员工',avatar:''}});
  if(p.endsWith('/dict-data/simple-list'))return ok([]);
  if(p===prefix+'orders')return ok({items:[row('Q-SPLIT'),row('Q-CLEAN')],total:2});
  if(p===prefix+'operations/exceptions')return ok([issue]);
  if(p===prefix+'audit') {const no=u.searchParams.get('orderNo');if(auditDelay && no==='Q-SPLIT'){auditDelay=false;await new Promise(r=>{auditRelease=r;auditStarted()});return ok([{createdAt:1700000000000,actorId:99,action:'ASSIGN',reason:'旧原单办理记录',beforeState:'WAIT_PAY',afterState:'REFUNDED'}])}return ok([])}
  if(p===prefix+'search') {const no=u.searchParams.get('value');if(searchDelay && no==='Q-SPLIT'){searchDelay=false;await new Promise(r=>{searchRelease=r;searchStarted()})}return ok([row(no)])}
  if(p===prefix+'retry') {if(retryDelay){retryDelay=false;await new Promise(r=>{retryRelease=r;retryStarted()})}if(retryFailure)return route.fulfill({json:{code:500,msg:'fixture failure'}});return ok({state:'REFUNDED',reason:'旧单处理完成'})}
  if(p===prefix+'exceptions/assign') {if(assignDelay){assignDelay=false;await new Promise(r=>{assignRelease=r;assignStarted()})}return ok({})}
  if(p==='/admin-api/order/cocoflash/shipment/trace')return ok({orders:[{memberId:'fixture',orderNo:'Q-SPLIT',packages:[]}],nextCursor:null});
  return ok([]);
 });
 await page.addInitScript(()=>{const now=Date.now();localStorage.setItem('ACCESS_TOKEN',JSON.stringify({c:now,e:now+600000,v:JSON.stringify('fixture-token')}))});
 const check=(v,m)=>{if(!v)throw Error(m)}, drawer=page.locator('.el-drawer:visible'), orderRow=no=>page.getByRole('row').filter({hasText:no});
 const close=async()=>{await drawer.locator('.el-drawer__close-btn').click();await drawer.waitFor({state:'hidden',timeout:12000})};
 const open=async no=>{await orderRow(no).getByRole('button',{name:'查看原单'}).click();await drawer.getByText(no,{exact:true}).waitFor({timeout:12000})};
 const settled=async p=>{const response=await wait(p,'delayed response did not complete');await wait(response.finished(),'delayed response body did not complete');await page.evaluate(()=>new Promise(r=>requestAnimationFrame(()=>requestAnimationFrame(r))))};
 await page.goto(base+'/ops/desk');await page.getByText('Q-CLEAN',{exact:true}).waitFor({timeout:55000});
 // A delayed audit may never paint the next original, even after it settles.
 auditDelay=true;await open('Q-SPLIT');await wait(auditReady,'audit did not start');await close();await open('Q-CLEAN');
 const auditResponse=page.waitForResponse(r=>new URL(r.url()).pathname===prefix+'audit'&&new URL(r.url()).searchParams.get('orderNo')==='Q-SPLIT',{timeout:12000});auditRelease();await settled(auditResponse);
 check(!(await drawer.innerText()).includes('旧原单办理记录'),'late audit leaked into another order');await close();
 // An earlier trace-based open may not re-open its target after a later explicit selection.
 await page.getByPlaceholder('输入完整批号').fill('FIXTURE-LOT');await page.getByRole('button',{name:'查批号'}).click();
 const trace=page.getByText('会员 fixture',{exact:false});await trace.waitFor();searchDelay=true;await trace.getByRole('button',{name:'查看原单'}).click();await wait(searchReady,'original lookup did not start');await open('Q-CLEAN');
 const searchResponse=page.waitForResponse(r=>new URL(r.url()).pathname===prefix+'search'&&new URL(r.url()).searchParams.get('value')==='Q-SPLIT',{timeout:12000});searchRelease();await settled(searchResponse);
 await drawer.getByText('Q-CLEAN',{exact:true}).waitFor();check(!(await drawer.innerText()).includes('Q-SPLIT'),'late lookup reopened another order');await close();
 // The action target is captured once; late completion cannot query or mark the next order.
 await orderRow('Q-SPLIT').getByRole('button',{name:'查看',exact:true}).click();await drawer.getByText('Q-SPLIT',{exact:true}).waitFor();
 await drawer.getByPlaceholder('填写处理原因（必填）').fill('本地夹具原因');retryDelay=true;await drawer.getByRole('button',{name:'重新核实原单'}).click();await wait(retryReady,'retry did not start');await close();await open('Q-CLEAN');
 const retryResponse=page.waitForResponse(r=>new URL(r.url()).pathname===prefix+'retry',{timeout:12000});retryRelease();await settled(retryResponse);
 const text=await drawer.innerText();check(!text.includes('旧单处理完成'),'old action result leaked into current order');check(!text.includes('由我处理此差异'),'old issue action leaked into current order');
 check(requests.filter(r=>r.path===prefix+'retry').length===1 && requests.find(r=>r.path===prefix+'retry').body.orderNo==='Q-SPLIT','retry must send the captured original once');
 check(!requests.some(r=>r.path===prefix+'search'&&r.params.value==='Q-CLEAN'),'old action must not request the newly selected original');
 await close();await open('Q-CLEAN');check(!(await drawer.innerText()).includes('旧单处理完成'),'later open retains old action result');await close();
 // Assignment uses its captured issue and must not perform an audit on a newer selection.
 await orderRow('Q-SPLIT').getByRole('button',{name:'查看',exact:true}).click();await drawer.getByText('Q-SPLIT',{exact:true}).waitFor();
 await drawer.getByPlaceholder('填写处理原因（必填）').fill('本地夹具认领');assignDelay=true;await drawer.getByRole('button',{name:'由我处理此差异'}).click();await wait(assignReady,'assignment did not start');await close();await open('Q-CLEAN');
 const cleanAudits=requests.filter(r=>r.path===prefix+'audit'&&r.params.orderNo==='Q-CLEAN').length;
 const assignResponse=page.waitForResponse(r=>new URL(r.url()).pathname===prefix+'exceptions/assign',{timeout:12000});assignRelease();await settled(assignResponse);
 check(!(await drawer.innerText()).includes('已记录处理人'),'old assignment result leaked into current order');
 check(requests.filter(r=>r.path===prefix+'audit'&&r.params.orderNo==='Q-CLEAN').length===cleanAudits,'old assignment must not request the new order audit');
 check(requests.find(r=>r.path===prefix+'exceptions/assign').body.orderNo==='Q-SPLIT','assignment must use the captured original');await close();
 // Same-order actions still issue once and show their own result.
 await orderRow('Q-SPLIT').getByRole('button',{name:'查看',exact:true}).click();await drawer.getByText('Q-SPLIT',{exact:true}).waitFor();
 await drawer.getByPlaceholder('填写处理原因（必填）').fill('本地夹具正常流程');await drawer.getByRole('button',{name:'由我处理此差异'}).click();await drawer.getByText('已记录处理人').waitFor();
 await drawer.getByRole('button',{name:'重新核实原单'}).click();await drawer.getByText(/旧单处理完成/).waitFor();
 check(requests.filter(r=>r.path===prefix+'retry').length===2,'normal retry must issue once');
 check(requests.filter(r=>r.path===prefix+'exceptions/assign').length===2,'normal assignment must issue once');
 // Ordinary failure is shown for its own order, but a late failure cannot affect another.
 retryFailure=true;await drawer.getByRole('button',{name:'重新核实原单'}).click();await drawer.getByText('资料暂不可查，请稍后重试').waitFor();
 retryReady=new Promise(r=>retryStarted=r);retryDelay=true;await drawer.getByRole('button',{name:'重新核实原单'}).click();await wait(retryReady,'failing retry did not start');await close();await open('Q-CLEAN');
 const failResponse=page.waitForResponse(r=>new URL(r.url()).pathname===prefix+'retry',{timeout:12000});retryRelease();await settled(failResponse);
 check(!(await drawer.innerText()).includes('资料暂不可查，请稍后重试'),'late failure leaked into current order');
 check(errors.length===0,'uncaught page errors: '+errors.join(','));
 return {checks:['late audit','late original lookup','late retry target','late assignment target','issue isolation','later open','normal retry','normal assignment','ordinary failure','late failure'],passed:10,total:10};
}
