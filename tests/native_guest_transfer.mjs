import assert from 'node:assert/strict'
import {readFile} from 'node:fs/promises'
import * as logic from '../yshop-drink-uniapp-vue3/pages-cocoflash/cart-logic.mjs'
import * as catalog from '../yshop-drink-uniapp-vue3/components/cocoflash/catalog-logic.mjs'
const base='http://127.0.0.1:48582/app-api', root=new URL('../yshop-drink-uniapp-vue3/',import.meta.url)
let source=await readFile(new URL('pages-cocoflash/cart-store.js',root),'utf8')
source=source.replace("import { catalogApiBase } from '@/components/cocoflash/mode'",`const catalogApiBase='${base}'`).replace("import { scope, addLine, mergeGuestLines } from './cart-logic.mjs'",`import { scope, addLine, mergeGuestLines } from '${new URL('pages-cocoflash/cart-logic.mjs',root).href}'`).replace("import { scopedToken } from '@/components/cocoflash/catalog-logic.mjs'",`import { scopedToken } from '${new URL('components/cocoflash/catalog-logic.mjs',root).href}'`).replace("import { isOriginalOrderNo } from './order-logic.mjs'",`import { isOriginalOrderNo } from '${new URL('pages-cocoflash/order-logic.mjs',root).href}'`)
const c=await import('data:text/javascript;base64,'+Buffer.from(source).toString('base64'))
function env(){const values=new Map();let removeFail=false,memberWriteFail=false;const uni={getStorageSync:k=>values.get(k),setStorageSync:(k,v)=>{if(memberWriteFail&&k.includes(':member:'))throw Error('write failed');values.set(k,structuredClone(v))},removeStorageSync:k=>{if(removeFail&&k.endsWith(':guest'))throw Error('remove failed');values.delete(k)}};globalThis.uni=uni;return {uni,values,failRemove:v=>{removeFail=v},failMember:v=>{memberWriteFail=v}}}
function auth(u,id){u.setStorageSync('catalogTokenOrigin','http://127.0.0.1:48582');u.setStorageSync('catalogAccessToken','synthetic-'+id);u.setStorageSync('catalogMemberId',id)}
function guest(u){u.removeStorageSync('catalogTokenOrigin');u.removeStorageSync('catalogAccessToken');u.removeStorageSync('catalogMemberId')}
const lens={skuId:31,productId:7,displayName:'Lens',values:{power:'0'},unitFen:1200},bag={skuId:32,productId:8,displayName:'Bag',values:{},unitFen:1800}
const ref=v=>({value:v}),computed=f=>({get value(){return f()}})
const script=(await readFile(new URL('components/cocoflash/CartBody.vue',root),'utf8')).match(/<script setup>([\s\S]*?)<\/script>/)[1].replace(/^import .*$/gm,'')
function cartPage(u,calls,rolePrice=900,role='STORE',products){
 let modal
 u.showModal=o=>{modal=o.success}
 const quotedLine=x=>{
   const sku=products?.flatMap(p=>p.skus).find(s=>s.id===x.skuId)
   return {...x,productId:sku?.originalProductId,values:sku?.values,unitFen:x.skuId===31?rolePrice:1800,buyable:true}
 }
 const deps={ref,computed,onShow:()=>{},onMounted:()=>{},defineExpose:()=>{},defineProps:()=>({embedded:false}),defineEmits:()=>()=>{},...logic,...catalog,...c,catalogApiBase:base,token:()=>u.getStorageSync('catalogAccessToken')||'',specification:()=>'',uni:u,call:async(path,method,data)=>{calls.push([path,data]);if(path.includes('/catalog'))return products || [{skus:[{id:31,priceFen:rolePrice,buyable:true,availableBoxes:20},{id:32,priceFen:1800,buyable:true,availableBoxes:20}]}];if(path.includes('/address/list'))return [{id:1,isDefault:1}];if(path.endsWith('/quote'))return {quoteId:'q',snapshot:{role,canSubmit:true,lines:data.lines.map(quotedLine)}};throw Error(path)}}
 const ui=new Function(...Object.keys(deps),script+'\nreturn {refresh,confirmGuest,resolveReview,toggle,change,selectedCount,estimate,lines,guestAvailable,error,decorated,canReview}')(...Object.values(deps))
 return {ui,answer:r=>modal(r)}
}
const flush=()=>new Promise(r=>setImmediate(r))
// A decrement from one removes exactly one line in each account scope.
for(const member of [false,true]){
 const {uni}=env();if(member)auth(uni,17)
 c.writeCart([{...lens,boxes:1,selected:true},{...bag,boxes:2,selected:true}])
 const {ui}=cartPage(uni,[]);await ui.refresh();ui.change(31,0);await flush()
 assert.deepEqual(c.readCart().map(x=>[x.skuId,x.boxes]),[[32,2]])
}
console.log('PASS guest and member decrement removes only the selected SKU')
// A cancelled original retains edited cart and makes restoration idempotent.
{
 const {uni}=env();auth(uni,12)
 const orderNo='1234567890123456789'
 c.writeCart([{...lens,boxes:3,selected:true}])
 c.writeIntent({orderNo,quoteId:'q',submissionKey:'test'})
 assert.equal(c.retainCancelledIntent({orderNo,state:'LOCK_PENDING'}),false)
 assert.equal(c.retainCancelledIntent({orderNo:'1234567890123456788',state:'CANCELLED'}),false)
 assert.equal(c.retainCancelledIntent({orderNo,state:'CANCELLED'}),true)
 assert.equal(c.readIntent(),null)
 c.restoreCancelledOrder({orderNo,state:'CANCELLED',lines:[{...lens,lineId:'l',boxes:1}]})
 assert.equal(c.readCart()[0].boxes,3)
 assert.equal(c.retainCancelledIntent({orderNo,state:'CANCELLED'}),false)
}
// Independent reviewer scenario: refusal and explicit consent preserve selection.
{
 const {uni}=env(), calls=[];c.addToCart(lens,2);c.addToCart(bag,1);c.writeCart(c.readCart().map(x=>({...x,selected:x.skuId===31})));auth(uni,44)
 const {ui,answer}=cartPage(uni,calls,1200);await ui.refresh();ui.confirmGuest();answer({confirm:false});assert.equal(c.readGuestCart().length,2);assert.equal(c.readCart().length,0)
 ui.confirmGuest();answer({confirm:true});await flush();assert.deepEqual(c.readCart().map(x=>[x.skuId,x.boxes,x.selected]),[[31,2,true],[32,1,false]]);assert.equal(ui.selectedCount.value,2);assert.equal(ui.estimate.value,2400);assert.deepEqual(calls.filter(([p])=>p.endsWith('/quote')).at(-1)[1].lines,[{skuId:31,boxes:2}])
}
// All, none and previously absent selection remain explicit.
for(const selections of [[true,true],[false,false]]){
 const {uni}=env();c.writeCart([{...lens,boxes:1,selected:selections[0]},{...bag,boxes:2,selected:selections[1]}]);auth(uni,1);const result=c.importGuestCart();assert.deepEqual(result.map(x=>x.selected),selections);assert.equal(logic.selectedLines(result).length,selections[0]?2:0)
}
{
 const {uni}=env();c.writeCart([{...lens,boxes:1}]);auth(uni,1);const line=c.importGuestCart()[0];assert.equal(line.selected,false);assert.deepEqual(line.selectionReview,{selectedBoxes:0,unselectedBoxes:0,unknownBoxes:1});assert.deepEqual(logic.selectedLines([line]),[])
}
// Conflicting selections for the same SKU are retained but excluded until a choice.
for(const [memberSelected,guestSelected] of [[true,false],[false,true]]){
 const {uni}=env(),calls=[];c.writeCart([{...lens,boxes:2,selected:guestSelected}]);auth(uni,1);c.writeCart([{...lens,boxes:1,selected:memberSelected},{...bag,boxes:1,selected:true}]);const {ui,answer}=cartPage(uni,calls);await ui.refresh();ui.confirmGuest();answer({confirm:true});await flush()
 const line=c.readCart().find(x=>x.skuId===31);assert.equal(line.boxes,3);assert.equal(line.selected,false);assert.deepEqual(line.selectionReview,{selectedBoxes:memberSelected?1:2,unselectedBoxes:memberSelected?2:1,unknownBoxes:0});assert.deepEqual(calls.filter(([p])=>p.endsWith('/quote')).at(-1)[1].lines,[{skuId:32,boxes:1}]);assert.equal(ui.selectedCount.value,1);assert.equal(ui.estimate.value,1800)
 ui.toggle(31);ui.change(31,4);assert.ok(c.readCart().find(x=>x.skuId===31).selectionReview);assert.throws(()=>logic.setBoxes(c.readCart(),31,4),/先确认/);assert.throws(()=>logic.resolveSelection({...line,selectionReview:{...line.selectionReview,selectedBoxes:99}},true),/异常/)
 ui.resolveReview(31,true);await flush();assert.equal(ui.selectedCount.value,4);assert.equal(ui.estimate.value,4500);assert.deepEqual(calls.filter(([p])=>p.endsWith('/quote')).at(-1)[1].lines,[{skuId:31,boxes:3},{skuId:32,boxes:1}])
}
// Matching selection on an existing SKU combines quantities without inventing a conflict.
for(const selected of [true,false]){
 const {uni}=env();c.writeCart([{...lens,boxes:2,selected}]);auth(uni,1);c.writeCart([{...lens,boxes:1,selected}]);const line=c.importGuestCart()[0];assert.equal(line.boxes,3);assert.equal(line.selected,selected);assert.equal(line.selectionReview,undefined)
}
// Prices are always re-read and quoted for the current buyer role.
for(const [role,price] of [['RETAIL',1200],['STORE',900],['WHOLESALE',700]]){
 const {uni}=env(),calls=[];c.writeCart([{...lens,boxes:2,selected:true},{...bag,boxes:1,selected:false}]);auth(uni,1);const {ui,answer}=cartPage(uni,calls,price,role);await ui.refresh();ui.confirmGuest();answer({confirm:true});await flush();assert.equal(ui.selectedCount.value,2);assert.equal(ui.estimate.value,price*2);assert.deepEqual(calls.filter(([p])=>p.endsWith('/quote')).at(-1)[1].lines,[{skuId:31,boxes:2}])
}
// An explicitly unselected guest basket produces no quote.
{
 const {uni}=env(),calls=[];c.writeCart([{...lens,boxes:2,selected:false},{...bag,boxes:1,selected:false}]);auth(uni,1);const {ui,answer}=cartPage(uni,calls);await ui.refresh();ui.confirmGuest();answer({confirm:true});await flush();assert.equal(ui.selectedCount.value,0);assert.equal(ui.estimate.value,0);assert.equal(calls.filter(([p])=>p.endsWith('/quote')).length,0)
}
// Duplicate same-choice rows consolidate; mixed duplicates require review.
{
 const {uni}=env();c.writeCart([{...lens,boxes:1,selected:true},{...lens,boxes:2,selected:false}]);c.markShortages([{skuId:31,missingBoxes:1}]);auth(uni,1);c.writeCart([{...bag,boxes:1,selected:true}]);c.markShortages([{skuId:32,missingBoxes:1}]);const result=c.importGuestCart();const line=result.find(x=>x.skuId===31);assert.equal(line.boxes,3);assert.deepEqual(line.selectionReview,{selectedBoxes:1,unselectedBoxes:2,unknownBoxes:0});assert.ok(c.readBlocked()['31']);assert.ok(c.readBlocked()['32']);assert.deepEqual(logic.selectedLines(result),[{skuId:32,boxes:1}])
 const held=logic.resolveSelection(line,false);assert.equal(held.selected,false);assert.equal(held.selectionReview,undefined)
}
// Inconsistent identity is rejected before either basket changes.
{
 const {uni}=env();c.writeCart([{...lens,boxes:1,selected:false,values:{power:'1'}}]);auth(uni,1);c.writeCart([{...lens,boxes:1,selected:true}]);assert.throws(()=>c.importGuestCart(),/不一致/);assert.equal(c.readCart()[0].boxes,1);assert.equal(c.readGuestCart()[0].values.power,'1')
}
// A storage failure cannot duplicate an already written transfer on retry.
{
 const x=env(),u=x.uni;c.writeCart([{...lens,boxes:2,selected:true}]);auth(u,1);x.failRemove(true);assert.throws(()=>c.importGuestCart(),/再点一次/);assert.equal(c.readCart()[0].boxes,2);assert.equal(c.readGuestCart().length,1)
 guest(u);assert.throws(()=>c.writeCart([]),/正在转入/);auth(u,2);assert.throws(()=>c.importGuestCart(),/原账号/);assert.equal(c.readCart().length,0)
 auth(u,1);x.failRemove(false);assert.equal(c.importGuestCart()[0].boxes,2);assert.equal(c.readGuestCart().length,0);assert.equal(c.readCart()[0].boxes,2)
}
// Failure before the member write keeps guest goods and lets the same member retry.
{
 const x=env(),u=x.uni;c.writeCart([{...bag,boxes:1,selected:false}]);auth(u,1);x.failMember(true);assert.throws(()=>c.importGuestCart(),/未完成/);assert.equal(c.readGuestCart().length,1);assert.equal(c.readCart().length,0);x.failMember(false);assert.equal(c.importGuestCart()[0].selected,false)
}
// A delayed consent is never applied after switching to another account.
{
 const {uni}=env(),calls=[];c.writeCart([{...lens,boxes:1,selected:true}]);auth(uni,1);const {ui,answer}=cartPage(uni,calls);await ui.refresh();ui.confirmGuest();auth(uni,2);answer({confirm:true});await flush();assert.equal(c.readCart().length,0);assert.equal(c.readGuestCart().length,1)
}
// A pending original order remains the same original if guest items are transferred.
{
 const {uni}=env();c.writeCart([{...bag,boxes:1,selected:false}]);auth(uni,1);c.writeCart([{...lens,boxes:1,selected:true}]);const no='aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa';c.writeIntent({orderNo:no,quoteId:'q-old',submissionKey:'original-key',cartSnapshot:[{skuId:31,boxes:1}]});c.importGuestCart();assert.equal(c.readIntent().submissionKey,'original-key');assert.equal(c.readIntent().orderNo,no);assert.equal(c.readCart().length,2)
 const order={orderNo:no,state:'WAIT_PAY',lines:[{lineId:'original-line',skuId:31,boxes:1}]};assert.equal(c.markSubmitted(order),true);assert.equal(c.readCart().length,1);assert.equal(c.readCart()[0].skuId,32)
}
// The catalog uses the current role-visible product price, never a guest cached amount.
{
 const {uni}=env();auth(uni,1);c.writeCart([{...lens,boxes:2,selected:true,unitFen:1200}]);let activePrice=900
 const catalogScript=(await readFile(new URL('components/cocoflash/Catalog.vue',root),'utf8')).match(/<script setup>([\s\S]*?)<\/script>/)[1].replace(/^import .*$/gm,'')
 uni.getStorageSync=uni.getStorageSync.bind(uni);uni.request=o=>{if(o.url.endsWith('/catalog')){o.success({statusCode:200,data:{code:0,data:[{skus:[{id:31,priceFen:activePrice}]}]}});o.complete()}else o.success({statusCode:200,data:{code:0,data:[]}})}
 const deps={ref,computed,watch:()=>{},onMounted:()=>{},defineProps:()=>({apiBase:base}),defineExpose:()=>{},...catalog,readCart:c.readCart,addToCart:c.addToCart,buyerToken:()=>'',buyerCall:async()=>{},cookie:{get:k=>uni.getStorageSync(k)},uni}
 const view=new Function(...Object.keys(deps),catalogScript+'\nreturn {refreshOnShow,cartCount,cartTotal}')(...Object.values(deps));view.refreshOnShow();assert.equal(view.cartCount.value,2);assert.equal(view.cartTotal.value,1800)
 activePrice=null;view.refreshOnShow();assert.equal(view.cartCount.value,2);assert.equal(view.cartTotal.value,null)
}
console.log('PASS: refusal, all/none/mixed selection, same-SKU conflicts, role prices, shortages, identity and interrupted transfer recovery')

// The display card is shared. Each real combination keeps its own source and price.
{
 const {specification}=await import('../yshop-drink-uniapp-vue3/pages-cocoflash/after-sale-logic.mjs')
 const {uni}=env()
 const dimensions=[{key:'shade_2',name:'花色'},{key:'lens_power',name:'Power',unit:'D'},{key:'bundle',name:'包装'}]
 const row=(id,originalProductId,shade,power,priceFen,stock)=>({
   id,originalProductId,values:{shade_2:shade,lens_power:power,bundle:'10片'},priceFen,availableBoxes:stock,buyable:stock>0
 })
 const brown=row(801,91,'棕','0',1800,6)
 const grey=row(802,92,'灰','-1.25',2100,5)
 const soldOut=row(803,93,'棕','-1.25',2250,0)
 const group={id:91,displayName:'Synthetic',dimensions,skus:[brown,grey,soldOut]}
 console.log('RAW grouped customer row',grey)
 uni.request=o=>{
   o.success({statusCode:200,data:{code:0,data:o.url.endsWith('/catalog')?[group]:[]}})
   o.complete?.()
 }
 uni.showToast=o=>assert.fail(o.title)
 const catalogScript=(await readFile(new URL('components/cocoflash/Catalog.vue',root),'utf8')).match(/<script setup>([\s\S]*?)<\/script>/)[1].replace(/^import .*$/gm,'')
 const deps={ref,computed,watch(){},defineProps:()=>({apiBase:base}),defineExpose(){},...catalog,
   readCart:c.readCart,addToCart:c.addToCart,buyerToken:()=>'',cookie:{get:()=>''},uni}
 const app=new Function(...Object.keys(deps),catalogScript+'\nreturn {refreshOnShow,products,openProduct,choose,sku,choices,blocker,confirmSelection,confirmation,cartTotal}')(...Object.values(deps))
 app.refreshOnShow()
 const card=app.products.value[0]
 assert.deepEqual(card.dimensions.map(catalog.dimensionName),['花色','Power','包装'])
 assert.deepEqual(catalog.initialChoices(card),{bundle:'10片'})
 app.openProduct(card)
 app.choose('shade_2','灰')
 assert.equal(catalog.possible(card,app.choices.value,'lens_power','0'),false,'unlisted combination must stay disabled')
 app.choose('lens_power','0')
 assert.equal(app.sku.value,null)
 app.confirmSelection()
 assert.deepEqual(c.readCart(),[])
 app.choose('lens_power','-1.25')
 assert.equal(app.sku.value.id,802)
 app.confirmSelection()
 assert.match(app.confirmation.value,/Power -1.25 D/)
 assert.equal(app.cartTotal.value,2100)
 const saved=c.readCart()[0]
 assert.equal(saved.productId,92,'group anchor must not replace original product')
 assert.equal(saved.skuId,802)
 assert.deepEqual(saved.values,grey.values)
 assert.match(specification(saved.values,saved.dimensions),/Power \(D\): -1.25/)
 app.openProduct(card)
 app.choose('shade_2','棕')
 app.choose('lens_power','-1.25')
 assert.equal(app.sku.value.id,803)
 assert.equal(app.blocker.value,'缺货')
 app.confirmSelection()
 assert.deepEqual(c.readCart(),[saved])
 for (const skus of [
   [grey,{...grey,id:804}], [grey,{...brown,id:802}], [{...grey,id:null}],
   [{...grey,originalProductId:0}], [{...grey,id:Number.MAX_SAFE_INTEGER+1}]
 ]) {
   assert.equal(catalog.selectedSku({...group,skus},grey.values),null,'ambiguous or invalid source')
 }
 assert.equal(catalog.selectedSku(group,{...grey.values,other:'X'}),null)
 assert.equal(catalog.selectedSku(group,{...grey.values,lens_power:catalog.MISSING}),null)
 assert.equal(catalog.selectedSku({...group,dimensions:[...dimensions,dimensions[0]]},grey.values),null)
 const legacy={...group,id:777,skus:[{...brown,originalProductId:undefined}]}
 app.openProduct(legacy)
 app.confirmSelection()
 assert.equal(c.readCart()[1].productId,777,'ordinary products retain the fallback ID')
 c.writeCart([saved])
 const reordered={...saved,values:{bundle:'10片',lens_power:'-1.25',shade_2:'灰'},dimensions:[...saved.dimensions].reverse(),unitFen:1800}
 c.addToCart(reordered,1)
 assert.equal(c.readCart()[0].boxes,2)
 assert.equal(c.readCart()[0].productId,92)
 const before=c.readCart()
 for (const patch of [{productId:91},{values:brown.values},{values:undefined},
   {dimensions:[{...dimensions[0],name:'Different'},...dimensions.slice(1)]}]) {
   assert.throws(()=>c.addToCart({...saved,...patch},1),/不一致/)
   assert.deepEqual(c.readCart(),before,'rejected re-add must not mutate the original')
   auth(uni,42)
   c.writeCart([{...saved,...patch}])
   assert.throws(()=>c.importGuestCart(),/不一致/)
   assert.deepEqual(c.readGuestCart(),before)
   assert.deepEqual(c.readCart(),[{...saved,...patch}])
   guest(uni)
 }
 auth(uni,42)
 c.writeCart([reordered])
 const merged=c.importGuestCart()
 assert.equal(merged[0].productId,92)
 assert.deepEqual(logic.selectedLines(merged),[{skuId:802,boxes:3}])
 const calls=[]
 const page=cartPage(uni,calls,900,'STORE',[group]).ui
 await page.refresh()
 assert.equal(page.canReview.value,true)
 assert.deepEqual(calls.find(([p])=>p.endsWith('/quote'))[1].lines,[{skuId:802,boxes:3}])
 for(const replacement of [{...grey,originalProductId:90},{...grey,values:brown.values}]){
   const staleCalls=[]
   const stale=cartPage(uni,staleCalls,900,'STORE',[{...group,skus:[replacement]}]).ui
   await stale.refresh()
   assert.equal(stale.canReview.value,false)
   assert.match(stale.decorated.value[0].problem,/规格已变化/)
   assert.equal(staleCalls.some(([p])=>p.endsWith('/quote')),false)
 }
 c.writeCart([{...saved,selected:false}])
 c.addToCart(saved,1)
 assert.deepEqual(logic.selectedLines(c.readCart()),[],'mixed selections must await review')
 assert.equal(c.readCart()[0].selectionReview.selectedBoxes,1)
 console.log('PASS: grouped sparse sources, exact options, labels, availability, changed mappings, explicit transfer and quote IDs')
}
