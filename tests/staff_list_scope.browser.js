async page => {
 const base=process.env.STAFF_FIXTURE_BASE || 'http://127.0.0.1:5517', root='/admin-api/order/cocoflash/', menu=[{id:7,parentId:0,name:'商城',path:'/ops',visible:true,children:[{id:8,parentId:7,name:'订单查询',path:'desk',component:'mall/order/cocoflash/desk/index',componentName:'CocoflashTransactionDesk',visible:true,keepAlive:true}]}];
 const row=no=>({orderNo:no,state:'WAIT_PAY',role:'RETAIL',totalFen:100,originalRead:'COMPLETE',supplierRead:'UNKNOWN',merchantRead:'UNKNOWN',refundRead:'UNKNOWN',shipment:null,lines:[]});
 let blockList=false,releaseList,listStart,blockTrace=false,releaseTrace,traceStart;const listStarted=new Promise(r=>listStart=r),traceStarted=new Promise(r=>traceStart=r),errors=[];
 const wait=(promise,label)=>{let timer;return Promise.race([promise,new Promise((_,reject)=>{timer=setTimeout(()=>reject(Error(label)),12000)})]).finally(()=>clearTimeout(timer))};
 page.on('pageerror',e=>errors.push(e.message));
 await page.route('**/*',async route=>{const u=new URL(route.request().url()),p=u.pathname;if(u.origin!==base)return route.abort();if(!p.startsWith('/admin-api/'))return route.continue();const ok=data=>route.fulfill({json:{code:0,data}});
  if(p.endsWith('/get-permission-info'))return ok({permissions:['order:store-order:query'],menus:menu,roles:['staff'],user:{id:1,nickname:'员工',avatar:''}});
  if(p.endsWith('/dict-data/simple-list'))return ok([]);
  if(p===root+'desk/orders'){if(blockList){blockList=false;await new Promise(r=>{releaseList=r;listStart()});return ok({items:[row('STALE-LIST')],total:1})}return ok({items:[row('INITIAL')],total:1})}
  if(p===root+'desk/search'){if(blockList && u.searchParams.get('value')==='OLD-SEARCH'){blockList=false;await new Promise(r=>{releaseList=r;listStart()});return ok([row('STALE-LIST')])}return ok([row('NEW-SEARCH')])}
  if(p===root+'desk/operations/exceptions')return ok([]);
  if(p===root+'shipment/trace'){const lot=u.searchParams.get('lot');if(blockTrace&&lot==='OLD-LOT'){blockTrace=false;await new Promise(r=>{releaseTrace=r;traceStart()});return ok({orders:[{memberId:'OLD',orderNo:'OLD',packages:[]}],nextCursor:null})}return ok({orders:[{memberId:'NEW',orderNo:'NEW',packages:[]}],nextCursor:null})}
  return ok([]);
 });
 await page.addInitScript(()=>{const now=Date.now();localStorage.setItem('ACCESS_TOKEN',JSON.stringify({c:now,e:now+600000,v:JSON.stringify('fixture-token')}))});
 const check=(v,m)=>{if(!v)throw Error(m)}, settled=async p=>{const r=await wait(p,'delayed response did not arrive');await wait(r.finished(),'delayed response body did not finish');await page.evaluate(()=>new Promise(r=>requestAnimationFrame(()=>requestAnimationFrame(r))))};
 await page.goto(base+'/ops/desk');await page.getByText('INITIAL',{exact:true}).waitFor({timeout:55000});
 blockList=true;await page.getByPlaceholder('输入完整号码').fill('OLD-SEARCH');await page.getByRole('button',{name:'查询',exact:true}).click();await wait(listStarted,'first search did not start');
 await page.getByPlaceholder('输入完整号码').fill('NEW-SEARCH');await page.getByRole('button',{name:'查询',exact:true}).click();await page.getByText('NEW-SEARCH',{exact:true}).waitFor();
 const oldList=page.waitForResponse(r=>new URL(r.url()).pathname===root+'desk/search'&&new URL(r.url()).searchParams.get('value')==='OLD-SEARCH',{timeout:12000});releaseList();await settled(oldList);
 check(await page.getByText('NEW-SEARCH',{exact:true}).count()===1 && await page.getByText('STALE-LIST',{exact:true}).count()===0,'older search must not replace newer search');
 blockTrace=true;await page.getByPlaceholder('输入完整批号').fill('OLD-LOT');await page.getByRole('button',{name:'查批号'}).click();await wait(traceStarted,'trace request did not start');
 await page.getByPlaceholder('输入完整批号').fill('NEW-LOT');await page.getByRole('button',{name:'查批号'}).click();await page.getByText('会员 NEW',{exact:false}).waitFor();
 const oldTrace=page.waitForResponse(r=>new URL(r.url()).pathname===root+'shipment/trace'&&new URL(r.url()).searchParams.get('lot')==='OLD-LOT',{timeout:12000});releaseTrace();await settled(oldTrace);
 check(await page.getByText('会员 NEW',{exact:false}).count()===1 && await page.getByText('会员 OLD',{exact:false}).count()===0,'older lot must not replace newer trace');
 check(errors.length===0,'uncaught page errors: '+errors.join(','));return {checks:['late search','late trace'],passed:2,total:2};
}
