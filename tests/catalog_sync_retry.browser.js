async page => {
 const base='http://127.0.0.1:5432', prefix='/admin-api/product/cocoflash/', calls=[], outputs=[], errors=[];
 let account='staff', source='local-synthetic', listFailure=false, syncState='SUCCESS';
 const price=(retailFen,storeFen,wholesaleFen)=>({retailFen,storeFen,wholesaleFen});
 const required={required:true,number:'SYNTHETIC-CERT',documentUrl:'/sample/fake.png',validUntil:'2099-12-31'};
 const sku=(id,erpSkuCode,values,availableBoxes,prices,issues=[])=>({id,erpSkuCode,values,availableBoxes,prices,issues,active:true,published:true,barcode:'BAR'+id});
 const fixture=[
 {id:1,version:11,sourceCode:'A-ERP',displayName:'云柔日抛',description:'可编辑草稿',image:'',category:'日抛',sort:0,status:'ON_SALE',registration:required,dimensions:[{key:'dia',name:'镜片直径',unit:'mm'},{key:'color',name:'花色',unit:''},{key:'degree',name:'度数',unit:''},{key:'period',name:'抛期',unit:''}],skus:[sku(101,'TEST-A01',{dia:'14.2',color:'棕色',degree:'0 度',period:'日抛'},12,price(8800,null,6800)),sku(102,'TEST-A02',{dia:'14.5',color:'灰色',degree:'200 度',period:'日抛'},null,price(9100,8000,7100))],issues:[]},
 {id:2,version:1,sourceCode:'C-ERP',displayName:'随行护理盒',description:'唯一规格',image:'',category:'配件',sort:1,status:'ON_SALE',registration:{required:false,number:'',documentUrl:'',validUntil:null},dimensions:[{key:'pack',name:'包装',unit:''}],skus:[sku(201,'TEST-C01',{pack:'单个装'},8,price(1800,1500,1200))],issues:[]}];
 let syncScenario='six';
 const permissions=account=>['query',...(account==='staff'?['create','update']:[])].map(p=>'shop:store-product:'+p);
 const menus=[{id:2000,parentId:0,name:'商城中心',path:'/mall',icon:'merchant',visible:true,alwaysShow:true,children:[{id:2174,parentId:2000,name:'商品中心',path:'product',icon:'ep:shopping-cart',visible:true,alwaysShow:true,children:[{id:2168,parentId:2174,name:'商品管理',path:'store-product',icon:'ep:shopping-cart',component:'mall/product/storeProduct/index',componentName:'StoreProduct',visible:true,keepAlive:true}]}]}];
 await page.setViewportSize({width:1440,height:900});await page.setDefaultTimeout(55000);
 page.on('pageerror',e=>errors.push(e.message));
 await page.route('**/*',async route=>{
  const req=route.request(), u=new URL(req.url()),p=u.pathname;
  if(u.origin!==base)return route.abort();
  if(!p.startsWith('/admin-api/'))return route.continue();
  const body=req.postDataJSON(), method=req.method();
  calls.push({p,method,qs:u.search,body,auth:req.headers().authorization||null});
  const msg=(code,msg,data=null)=>route.fulfill({json:{code,msg,data}}),ok=data=>msg(0,'',data);
  if(p.endsWith('/get-permission-info'))return ok({permissions:permissions(account),menus,roles:[account],user:{id:30,avatar:'',nickname:account==='staff'?'本地测试编辑员':'本地只读员',deptId:1}});
  if(p.endsWith('/dict-data/simple-list'))return ok([]);
  if(p.endsWith('/notify-message/get-unread-count'))return ok(0);
  if(p.endsWith('/notice/page'))return ok({list:[],total:0});
  if(p===prefix+'page'){
   if(listFailure)return msg(500,'模拟列表读取失败');
   let q=u.searchParams.get('q');const list=q?fixture.filter(x=>x.displayName.includes(q)||x.sourceCode.includes(q)||x.skus.some(s=>s.barcode===q)):fixture;return ok({list,total:list.length});
  }
  if(p===prefix+'detail')return ok(fixture.find(x=>x.id===Number(u.searchParams.get('id'))));
  if(p===prefix+'categories')return ok([]);
  if(p===prefix+'sync-status')return ok({source,scope:'test',lastSuccess:{id:1,startedAt:'2026-12-10T12:00:00Z',completedAt:'2026-12-10T12:01:00Z',state:'SUCCESS',reason:'',affected:[]},lastAttempt:{id:2,startedAt:'2026-12-10T12:02:00Z',completedAt:'2026-12-10T12:03:00Z',state:syncState,reason:syncState==='FAILED'?'第 2 页读取失败':'',affected:[]}});
  if(p===prefix+'sync') {
   if (syncScenario==='failure') {syncState='FAILED'; return msg(500,'模拟同步失败');}
   syncState='SUCCESS';
   fixture[0].description='同步后版本';
   return ok({products:2,skus:3,issues:syncScenario==='six'?6:0});
  }
  return ok(null);
 });
 await page.addInitScript(()=>{const now=Date.now();localStorage.setItem('ACCESS_TOKEN',JSON.stringify({c:now,e:now+600000,v:JSON.stringify('isolated-synthetic-token')}));});

 const b=name=>page.getByRole('button',{name,exact:true});
 const assert=(value,message)=>{if(!value)throw Error(message)};
 await page.goto(base+'/');
 await page.getByText('商品列表', { exact: true }).first().waitFor({ timeout: 55000 });
 await page.getByText('云柔日抛',{exact:true}).waitFor({timeout:55000});
 await b('同步商品').waitFor();
 assert(await page.getByRole('combobox',{name:'分类'}).isVisible(),'category filter must be visible');
 await b('更多筛选').click();
 await page.getByPlaceholder('问题代码').fill('MISSING_IMAGE');
 await b('搜索').click();
 assert(calls.filter(c=>c.p===prefix+'page').at(-1).qs.includes('issue=MISSING_IMAGE'),'issue filter must reach the page request');
 await b('重置').click();
 await b('收起筛选').click();
 assert((await page.locator('.catalog-heading').innerText()).includes('本地模拟货源'),'local label');
 syncScenario='failure';
 await b('同步商品').click();
 await page.getByText(/本地模拟货源同步失败/).waitFor();
 await page.getByText(/最近一次.*失败/).waitFor();
 let posts=calls.filter(c=>c.p===prefix+'sync').length;
 let pages=calls.filter(c=>c.p===prefix+'page').length;
 await page.locator('.el-alert').filter({hasText:'同步失败'}).getByRole('button',{name:'重试'}).click();
 await page.getByText(/本地模拟货源同步失败/).waitFor();
 assert(calls.filter(c=>c.p===prefix+'sync').length===posts+1,'failed sync retry must send exactly one POST');
 assert(calls.filter(c=>c.p===prefix+'page').length===pages,'failed sync retry must not refresh list');
 await b('搜索').click();
 await page.getByText(/本地模拟货源同步失败/).waitFor();
 assert(calls.filter(c=>c.p===prefix+'sync').length===posts+1,'list refresh must not retry or hide sync failure');
 syncScenario='zero';
 posts=calls.filter(c=>c.p===prefix+'sync').length;
 await page.locator('.el-alert').filter({hasText:'同步失败'}).getByRole('button',{name:'重试'}).click();
 await page.getByText('本地模拟货源同步完成：2 款商品、3 个货品；0 项问题').waitFor();
 await page.getByText(/最近一次.*完成/).waitFor();
 assert(calls.filter(c=>c.p===prefix+'sync').length===posts+1,'successful sync retry must send exactly one POST');
 assert(await page.getByText(/同步失败/).count()===0,'success must clear sync error');
 listFailure=true;
 await b('搜索').click();
 await page.getByText('模拟列表读取失败').waitFor();
 posts=calls.filter(c=>c.p===prefix+'sync').length;
 pages=calls.filter(c=>c.p===prefix+'page').length;
 listFailure=false;
 await page.locator('.el-alert').filter({hasText:'模拟列表读取失败'}).getByRole('button',{name:'重试'}).click();
 await page.getByText('模拟列表读取失败').waitFor({state:'hidden'});
 assert(calls.filter(c=>c.p===prefix+'sync').length===posts,'list retry must not sync');
 assert(calls.filter(c=>c.p===prefix+'page').length===pages+1,'list retry must load page once');
 source='jackyun-test-company-0002';
 const jackyunStatus=page.waitForResponse(r=>r.url().includes(prefix+'sync-status') && r.ok());
 await page.reload();
 await jackyunStatus;
 await page.locator('.catalog-heading').getByText(/吉客云隔离测试货源/).waitFor();
 await b('同步商品').waitFor();
 assert((await page.locator('.catalog-heading').innerText()).includes('吉客云隔离测试货源'),'Jackyun header label');
 await b('同步商品').click();
 await page.getByText('吉客云隔离测试货源同步完成：2 款商品、3 个货品；0 项问题').waitFor();
 source='future-source';
 const unknownStatus=page.waitForResponse(r=>r.url().includes(prefix+'sync-status') && r.ok());
 await page.reload();
 await unknownStatus;
 await page.locator('.sync-status').getByText(/商品货源同步/).waitFor();
 await b('同步商品').waitFor();
 assert((await page.locator('.catalog-heading').innerText()).includes('商品货源'),'unknown source neutral label');
 account='readonly'; await page.evaluate(()=>localStorage.clear()); await page.reload();
 await page.getByText('云柔日抛',{exact:true}).waitFor();
 assert(await b('同步商品').count()===0,'read-only user cannot sync');
 assert(errors.length===0,'uncaught page error: '+errors.join(', '));
 return {checks:['local label','repeat failed sync','list preserves sync failure','successful sync retry','list-only retry','Jackyun source','unknown source','read-only'],passed:8,total:8};
}
