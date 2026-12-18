import assert from 'node:assert/strict'
import {readFile} from 'node:fs/promises'
import {specification} from '../yshop-drink-uniapp-vue3/pages-cocoflash/after-sale-logic.mjs'
import {isOriginalOrder,orderStateText} from '../yshop-drink-uniapp-vue3/pages-cocoflash/order-logic.mjs'
import {selectedLines,validQuote,changes,noOrderCreated,noOrderResult,quoteMatchesSelection} from '../yshop-drink-uniapp-vue3/pages-cocoflash/cart-logic.mjs'
const source=await readFile(new URL('../yshop-drink-uniapp-vue3/pages-cocoflash/checkout.vue',import.meta.url),'utf8')
const script=source.match(/<script setup>([\s\S]*?)<\/script>/)[1].replace(/^import .*$/gm,'')
let scope='member-a',saved=null,requests=[],policy='REQUIRED',quoteNumber=0,delayQuote=false,releaseQuote
const snapshot={role:'RETAIL',lines:[{skuId:1,displayName:'镜片',boxes:1,unitFen:1000,lineFen:1000,buyable:true}],boxes:1,goodsFen:1000,freightFen:0,totalFen:1000,canSubmit:true}
const deps={ref:v=>({value:v}),computed:f=>({get value(){return f()}}),onShow:()=>{},specification,isOriginalOrder,orderStateText,token:()=>true,takeOwnAddress:()=>'',cartScope:()=>scope,clearIntent:()=>{saved=null},readCart:()=>[{skuId:1,boxes:1,unitFen:1000,selected:true}],readIntent:()=>saved,writeIntent:i=>{saved=structuredClone(i)},selectedLines,validQuote,changes,noOrderCreated,noOrderResult,quoteMatchesSelection,money:String,uni:{redirectTo:()=>{}}}
deps.call=async(path,method,data)=>{if(path.startsWith('/address/list'))return [{id:1,isDefault:1}];if(path.endsWith('/quote')){const result={quoteId:'q'+(++quoteNumber),snapshot,requiresConfirmation:false,retailNotice:{policy,version:'retail-lens-v1',text:'原文'}};if(delayQuote)return new Promise(resolve=>{releaseQuote=()=>resolve(result)});return result};if(path.endsWith('/submit')){requests.push(structuredClone(data));throw Error('断网')}throw Error(path)}
const make=new Function(...Object.keys(deps),script+'\nreturn {load,refreshQuote,submit,retryIntent,lensAccepted,quote,intent}')
const vm=make(...Object.values(deps));assert.equal(vm.lensAccepted.value,false);await vm.load();assert.equal(vm.lensAccepted.value,false);await vm.submit();assert.equal(requests.length,0);vm.lensAccepted.value=true;await vm.submit();assert.equal(requests.length,1);assert.equal(requests[0].retailNoticeAccepted,true);assert.equal(requests[0].retailNoticeVersion,'retail-lens-v1');await vm.retryIntent();assert.deepEqual(requests[1],requests[0]);saved=null;vm.intent.value=null;await vm.refreshQuote();assert.equal(vm.lensAccepted.value,false);await vm.submit();assert.equal(requests.length,2);scope='member-b';await vm.load();assert.equal(vm.lensAccepted.value,false)
delayQuote=true;const pending=vm.refreshQuote();await new Promise(r=>setImmediate(r));vm.lensAccepted.value=true;releaseQuote();await pending;assert.equal(vm.lensAccepted.value,false);delayQuote=false
policy='UNKNOWN';await vm.refreshQuote();vm.lensAccepted.value=true;await vm.submit();assert.equal(requests.length,2)
console.log('PASS: unchecked, accepted, replay, new quote/account and unknown classification')
