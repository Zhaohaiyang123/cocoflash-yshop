async page => {
 const base='http://127.0.0.1:5429', prefix='/admin-api/product/cocoflash/', calls=[], outputs=[], errors=[];
 const account='staff';
 const price=(retailFen,storeFen,wholesaleFen)=>({retailFen,storeFen,wholesaleFen});
 const required={required:true,number:'SYNTHETIC-CERT',documentUrl:'/sample/fake.png',validUntil:'2099-12-31'};
 const sku=(id,erpSkuCode,values,availableBoxes,prices,issues=[])=>({id,erpSkuCode,values,availableBoxes,prices,issues,active:true,published:true,barcode:'BAR'+id});
 const fixture=[
 {id:1,version:11,sourceCode:'A-ERP',displayName:'云柔日抛',description:'可编辑草稿',image:'',category:'日抛',sort:0,status:'ON_SALE',registration:required,dimensions:[{key:'dia',name:'镜片直径',unit:'mm'},{key:'color',name:'花色',unit:''},{key:'degree',name:'度数',unit:''},{key:'period',name:'抛期',unit:''}],skus:[sku(101,'TEST-A01',{dia:'14.2',color:'棕色',degree:'0 度',period:'日抛'},12,price(8800,null,6800)),sku(102,'TEST-A02',{dia:'14.5',color:'灰色',degree:'200 度',period:'日抛'},null,price(9100,8000,7100))],issues:[]},
 {id:2,version:1,sourceCode:'C-ERP',displayName:'随行护理盒',description:'唯一规格',image:'',category:'配件',sort:1,status:'ON_SALE',registration:{required:false,number:'',documentUrl:'',validUntil:null},dimensions:[{key:'pack',name:'包装',unit:''}],skus:[sku(201,'TEST-C01',{pack:'单个装'},8,price(1800,1500,1200))],issues:[]}];
 let syncScenario='six';
 const permissions=account=>['query',...(account==='staff'?['create','update']:[])].map(p=>'shop:store-product:'+p);
 const menus=[{id:2000,parentId:0,name:'商城中心',path:'/mall',icon:'merchant',visible:true,alwaysShow:true,children:[{id:2174,parentId:2000,name:'商品中心',path:'product',icon:'ep:shopping-cart',visible:true,alwaysShow:true,children:[{id:2168,parentId:2174,name:'商品管理',path:'store-product',icon:'ep:shopping-cart',component:'mall/product/storeProduct/index',componentName:'StoreProduct',visible:true,keepAlive:true}]}]}];
 await page.setViewportSize({width:1440,height:900});await page.setDefaultTimeout(8500);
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
   let q=u.searchParams.get('q');const list=q?fixture.filter(x=>x.displayName.includes(q)||x.sourceCode.includes(q)||x.skus.some(s=>s.barcode===q)):fixture;return ok({list,total:list.length});
  }
  if(p===prefix+'detail')return ok(fixture.find(x=>x.id===Number(u.searchParams.get('id'))));
  if(p===prefix+'categories')return ok([]);
  if(p===prefix+'history')return ok([]);
  if(p===prefix+'sync-status')return ok({source:'local-synthetic',scope:'local-all',lastSuccess:null,lastAttempt:null});
  if(p===prefix+'sync') {
   if (syncScenario==='failure') return msg(500,'模拟同步失败');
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
 const before=calls.filter(c=>c.p===prefix+'page').length;
 await b('同步商品').click();
 await page.getByText('本地模拟货源同步完成：2 款商品、3 个货品；6 项问题',{exact:true}).waitFor();
 assert(calls.filter(c=>c.p===prefix+'page').length===before+1,'success must refresh page');
 await page.getByRole('button', { name: /^编辑 / }).first().click();
 assert(await page.getByRole('textbox',{name:'商品说明'}).inputValue()==='同步后版本','detail must read updated server value');
 await page.locator('.editor').getByRole('button',{name:'关闭',exact:true}).click();
 await page.locator('.el-drawer:visible').waitFor({state:'hidden'});
 syncScenario='zero';
 await b('同步商品').click();
 await page.getByText('本地模拟货源同步完成：2 款商品、3 个货品；0 项问题',{exact:true}).waitFor();
 syncScenario='failure';
 const failureBefore=calls.filter(c=>c.p===prefix+'page').length;
 await b('同步商品').click();
 await page.getByText(/本地模拟货源同步失败：模拟同步失败/).waitFor();
 assert(calls.filter(c=>c.p===prefix+'page').length===failureBefore,'failed sync must not refresh');
 syncScenario='zero';
 await b('同步商品').click();
 await page.getByText('本地模拟货源同步完成：2 款商品、3 个货品；0 项问题',{exact:true}).waitFor();
 assert(await page.getByText(/本地模拟货源同步失败/).count()===0,'successful retry must clear prior error');
 assert(errors.length===0,'uncaught page error: '+errors.join(', '));
 return {checks: ['six issues and refresh','persisted detail readback','zero issues','failed sync','retry clears error'], passed:5, total:5};
}
