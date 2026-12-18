import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
let source=await readFile(new URL('../yshop-drink-uniapp-vue3/pages-cocoflash/cart-store.js',import.meta.url),'utf8')
source=source.replace("import { catalogApiBase } from '@/components/cocoflash/mode'", "const catalogApiBase='http://127.0.0.1:48582/app-api'").replace("import { scope, addLine, mergeGuestLines } from './cart-logic.mjs'",`import { scope, addLine, mergeGuestLines } from '${new URL('../yshop-drink-uniapp-vue3/pages-cocoflash/cart-logic.mjs',import.meta.url).href}'`)
source=source.replace("import { scopedToken } from '@/components/cocoflash/catalog-logic.mjs'",`import { scopedToken } from '${new URL('../yshop-drink-uniapp-vue3/components/cocoflash/catalog-logic.mjs',import.meta.url).href}'`)
source=source.replace("import { isOriginalOrderNo } from './order-logic.mjs'",`import { isOriginalOrderNo } from '${new URL('../yshop-drink-uniapp-vue3/pages-cocoflash/order-logic.mjs',import.meta.url).href}'`)
const storage=new Map();globalThis.uni={getStorageSync:k=>storage.get(k),setStorageSync:(k,v)=>storage.set(k,structuredClone(v)),removeStorageSync:k=>storage.delete(k)}
const cart=await import('data:text/javascript;base64,'+Buffer.from(source).toString('base64'))
cart.addToCart({skuId:1},2);cart.addToCart({skuId:1},1);assert.equal(cart.readCart()[0].boxes,3)
storage.set('catalogTokenOrigin','http://127.0.0.1:48582');storage.set('catalogAccessToken','synthetic');storage.set('catalogMemberId',1)
assert.equal(cart.readCart().length,0);assert.equal(cart.readGuestCart()[0].boxes,3)
cart.addToCart({skuId:2},1);cart.importGuestCart();assert.deepEqual(cart.readCart().map(x=>[x.skuId,x.boxes]),[[2,1],[1,3]]);assert.equal(cart.readGuestCart().length,0)
storage.set('catalogMemberId',2);assert.equal(cart.readCart().length,0)
cart.addToCart({skuId:3},4);storage.set('catalogMemberId',1);assert.equal(cart.readCart().length,2)
cart.writeIntent({quoteId:'q',submissionKey:'s'});storage.set('catalogMemberId',2);assert.equal(cart.readIntent(),null);storage.set('catalogMemberId',1);assert.equal(cart.readIntent().submissionKey,'s')
console.log('PASS: persisted same SKU, explicit guest import, account isolation and submission intent isolation (4 groups)')
const orderNo='aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa'
cart.writeIntent({quoteId:'q2',submissionKey:'s2',orderNo,cartSnapshot:[{skuId:77,boxes:2}]});cart.writeCart([{skuId:77,boxes:2,selected:true}])
const line={lineId:'line-1',skuId:77,productId:5,displayName:'A',values:{power:'0'},boxes:2,unitFen:1200}
assert.equal(cart.markSubmitted({orderNo,state:'LOCK_UNKNOWN',lines:[line]}),false);assert.equal(cart.readCart()[0].boxes,2)
assert.equal(cart.markSubmitted({orderNo,state:'WAIT_PAY',lines:[line]}),true);assert.equal(cart.readCart().length,0)
assert.equal(cart.markSubmitted({orderNo,state:'WAIT_PAY',lines:[line]}),false);assert.equal(cart.readCart().length,0)
assert.throws(()=>cart.restoreCancelledOrder({orderNo,state:'WAIT_PAY',lines:[line]}),/尚未确认取消/)
assert.equal(cart.restoreCancelledOrder({orderNo,state:'CANCELLED',lines:[line]}),true);assert.equal(cart.readCart()[0].boxes,2)
assert.equal(cart.restoreCancelledOrder({orderNo,state:'CANCELLED',lines:[line]}),false);assert.equal(cart.readCart()[0].boxes,2)
const pendingNo='bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb';cart.writeIntent({orderNo:pendingNo});assert.equal(cart.restoreCancelledOrder({orderNo:pendingNo,state:'CANCELLED',lines:[line]}),true);assert.equal(cart.readCart()[0].boxes,2)
console.log('PASS: unknown lock preserves cart, confirmed submission removes once, cancellation restores once, pending cancellation does not double (4 groups)')

const editedNo='cccccccccccccccccccccccccccccccc';cart.writeCart([{skuId:77,boxes:4,selected:true}]);cart.writeIntent({orderNo:editedNo,cartSnapshot:[{skuId:77,boxes:2}]});assert.equal(cart.markSubmitted({orderNo:editedNo,state:'WAIT_PAY',lines:[line]}),true);assert.equal(cart.readCart()[0].boxes,4);assert.equal(cart.restoreCancelledOrder({orderNo:editedNo,state:'CANCELLED',lines:[line]}),true);assert.equal(cart.readCart()[0].boxes,4)
console.log('PASS: changing cart while order is pending preserves current selections (1 group)')

const badNo='dddddddddddddddddddddddddddddddd';cart.writeIntent({orderNo:badNo,cartSnapshot:[{skuId:77,boxes:2},{skuId:88,boxes:2}]});assert.equal(cart.markSubmitted({orderNo:badNo,state:'WAIT_PAY',lines:[line,line]}),false);assert.throws(()=>cart.restoreCancelledOrder({orderNo:badNo,state:'CANCELLED',lines:[line,line]}),/明细不完整/)
console.log('PASS: duplicate order lines cannot modify the cart (1 group)')

const refundNo='eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee';cart.writeIntent({orderNo:refundNo});assert.equal(cart.restoreCancelledOrder({orderNo:refundNo,state:'REFUNDED',lines:[line]}),true)
console.log('PASS: refunded cancellation can request restoration (1 group)')

const adjacentA='1234567890123456788', adjacentB='1234567890123456789';cart.writeRestoreIntent(adjacentA,{restoreKey:'a'});cart.writeRestoreIntent(adjacentB,{restoreKey:'b'});assert.equal(cart.readRestoreIntent(adjacentA).restoreKey,'a');assert.equal(cart.readRestoreIntent(adjacentB).restoreKey,'b');assert.throws(()=>cart.writeRestoreIntent('0',{}),/订单编号无效/)
// A removed row does not erase a shortage; only an exact, fresh positive quote clears it.
cart.writeCart([{skuId:88,boxes:1,selected:true}]);cart.markShortages([{skuId:88,missingBoxes:1}])
cart.writeCart([]);cart.addToCart({skuId:88},1)
assert.match(cart.readBlocked()['88'],/库存不足/)
cart.reconcileBlockedQuote({snapshot:{lines:[{skuId:88,boxes:2,buyable:true}]}},[{skuId:88,boxes:1}]);assert.ok(cart.readBlocked()['88'])
cart.reconcileBlockedQuote({snapshot:{lines:[{skuId:88,boxes:1,buyable:false,reason:'缺货'}]}},[{skuId:88,boxes:1}]);assert.equal(cart.readBlocked()['88'],'缺货')
cart.reconcileBlockedQuote({snapshot:{lines:[{skuId:88,boxes:1,buyable:true}]}},[{skuId:88,boxes:1}]);assert.equal(cart.readBlocked()['88'],undefined)
console.log('PASS: shortage survives remove and re-add until exact positive quote')
