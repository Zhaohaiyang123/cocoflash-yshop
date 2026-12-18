async page => {
 const base='http://127.0.0.1:5432', prefix='/admin-api/product/cocoflash/', calls=[], outputs=[], errors=[];
 let account='staff', failUpload=false, failSave=false; const materialId='a'.repeat(32), documentId='b'.repeat(32), previousId='c'.repeat(32);
 const price=(retailFen,storeFen,wholesaleFen)=>({retailFen,storeFen,wholesaleFen});
 const required={required:true,number:'SYNTHETIC-CERT',documentUrl:'/app-api/product/cocoflash/demo-document',validUntil:'2099-12-31'};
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
  const method=req.method(); const body=req.headers()['content-type']?.includes('multipart/') ? null : req.postDataJSON();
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
  if(p===prefix+'sync-status')return ok({source:'local-synthetic',scope:'local-all',lastSuccess:{id:1,startedAt:'2026-12-10T12:00:00Z',completedAt:'2026-12-10T12:01:00Z',state:'SUCCESS',reason:'',affected:[],products:2,skus:3,issues:0},lastAttempt:{id:2,startedAt:'2026-12-10T12:02:00Z',completedAt:'2026-12-10T12:03:00Z',state:'FAILED',reason:'第 2 页缺失',affected:['A-ERP'],products:null,skus:null,issues:null}});
  if(p===prefix+'categories')return ok([]);
  if(p===prefix+'history')return ok([{id:7,productId:1,actorId:30,action:'PRESENTATION',previousVersion:10,newVersion:11,before:{registration:{documentUrl:'/app-api/product/cocoflash/material/'+previousId},skus:[{id:101,erpSkuCode:'TEST-A01',prices:price(8700,null,6800),published:true}]},after:{skus:[{id:101,erpSkuCode:'TEST-A01',prices:price(8800,null,6800),published:true}]},createdAt:'2026-12-10T12:01:00'}]);
  if(p===prefix+'material' && method==='POST') {
    if(failUpload)return msg(400,'文件内容无效');
    const kind=req.postData().includes('REGISTRATION')?'REGISTRATION':'IMAGE';
    const id=kind==='IMAGE'?materialId:documentId;
    return ok({id,url:'/app-api/product/cocoflash/material/'+id,kind,mediaType:kind==='IMAGE'?'image/png':'application/pdf'});
  }
  if([materialId,documentId,previousId].some(id=>p===prefix+'material/'+id)) return route.fulfill({status:200,contentType:'image/png',body:Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/a3sAAAAASUVORK5CYII=','base64')});
  if(p===prefix+'presentation') {
    if(failSave)return msg(409,'商品已被修改，请刷新后重试');
    fixture[0].image=body.image; fixture[0].registration=body.registration; fixture[0].version++; return ok(fixture[0]);
  }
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
 await page.getByText(/第 2 页缺失/).waitFor();
 await page.getByRole('button', { name: /^编辑 / }).first().click();
 await page.getByText('TEST-A01 零售价：¥87.00 → ¥88.00').waitFor();
 assert(await b('查看当前版本').count()===1,'existing local sample material must remain viewable');
 await b('查看之前注册资料').click();
 assert(calls.some(c=>c.p===prefix+'material/'+previousId),'previous preview must use protected staff endpoint');
 const imageInput=page.locator('input[type=file]').first();
 await imageInput.setInputFiles({name:'bad.txt',mimeType:'text/plain',buffer:Buffer.from('invalid')});
 await page.getByText('文件格式不支持或超过 5 MB，请重新选择').waitFor();
 assert(!calls.some(c=>c.p===prefix+'material'&&c.method==='POST'),'invalid local type must not upload');
 failUpload=true;
 await imageInput.setInputFiles({name:'bad.png',mimeType:'image/png',buffer:Buffer.from('invalid')});
 await page.getByText(/资料上传失败/).waitFor();
 failUpload=false;
 await imageInput.setInputFiles({name:'good.png',mimeType:'image/png',buffer:Buffer.from('png')});
 await page.getByText('文件已检查，请保存商品以使用此资料').waitFor();
 assert(fixture[0].image==='','upload alone must not publish');
 const pdfInput=page.locator('input[type=file]').nth(1);
 await pdfInput.setInputFiles({name:'registration.pdf',mimeType:'application/pdf',buffer:Buffer.from('%PDF-1.4 synthetic')});
 await page.getByText('文件已检查，请保存商品以使用此资料').waitFor();
 assert(fixture[0].registration.documentUrl==='/app-api/product/cocoflash/demo-document','registration upload alone must not publish');
 await b('查看待保存资料').first().click();
 assert(calls.some(c=>c.p===prefix+'material/'+materialId),'preview must use authenticated staff path');
 failSave=true;
 await b('保存修改').click();
 await page.getByText(/保存失败/).waitFor();
 assert(await page.getByText(/待保存/).count()>0,'stale save must preserve draft');
 failSave=false;
 await b('保存修改').click();
 await page.getByText('当前已保存：已保存的资料').first().waitFor();
 assert(fixture[0].image.endsWith(materialId) && fixture[0].registration.documentUrl.endsWith(documentId),'save must submit both selected materials');
 account='readonly';
 await page.evaluate(()=>localStorage.clear());
 await page.reload();
 await page.getByText('云柔日抛',{exact:true}).waitFor();
 assert(await page.getByRole('button', { name: /^编辑 / }).count()===0,'read-only staff must not see edit buttons');
 await page.getByRole('button', { name: /^查看 / }).first().click();
 assert(await page.locator('input[type=file]').count()===0,'read-only staff must not see file input');
 assert(await b('保存修改').count()===0,'read-only staff must not see save action');
 assert(errors.length===0,'uncaught page error: '+errors.join(', '));
 return {checks:['sync error status','human-readable audit','protected previous document','invalid extension','server rejected content','upload draft','protected preview','stale draft preserved','save readback','read-only staff'],passed:10,total:10};
}
