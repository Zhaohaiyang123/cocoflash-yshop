import assert from 'node:assert/strict'
import fs from 'node:fs'
import { createRequestScope } from '../yshop-drink-vue3/src/views/mall/order/cocoflash/desk/scope.mjs'
const source=fs.readFileSync(process.env.STAFF_DESK_SOURCE || 'yshop-drink-vue3/src/views/mall/order/cocoflash/desk/index.vue','utf8')
const start=source.indexOf('function clearView()'), end=source.indexOf('\nasync function trace(',start)
assert(start>=0 && end>start,'actual selection functions must be available')
const code=source.slice(start,end).replaceAll(':any','').replaceAll(':number','').replaceAll(':string','')
const visible={value:false},item={value:null},audit={value:[]},auditLoading={value:false},selectedIssue={value:null},reason={value:''},detailError={value:''},saving={value:false},shipmentRefreshStatus={value:'idle'},shipmentRefreshMessage={value:''},error={value:''},viewScope=createRequestScope(),shipmentRefresh={invalidate(){}},watch=()=>{},readAudit=async()=>{}
let release, reject
const request={get:({url})=>url.endsWith('/audit')?Promise.resolve([]):new Promise((resolve,fail)=>{release=resolve;reject=fail})}
const {open,openByNo,openIssue}=new Function('visible','item','audit','auditLoading','selectedIssue','reason','detailError','saving','shipmentRefreshStatus','shipmentRefreshMessage','error','viewScope','shipmentRefresh','watch','readAudit','request','root','msg',`${code};return {open,openByNo,openIssue}`)(visible,item,audit,auditLoading,selectedIssue,reason,detailError,saving,shipmentRefreshStatus,shipmentRefreshMessage,error,viewScope,shipmentRefresh,watch,readAudit,request,'/fixture',()=> 'failed')
let pending=openIssue({orderNo:'A',state:'OPEN',issueKey:'old'})
await open({orderNo:'B'});release([{orderNo:'A'}]);await pending
assert.equal(item.value.orderNo,'B','late exception lookup must not reopen A')
assert.equal(selectedIssue.value,null,'late exception lookup must not attach old issue to B')
pending=openByNo('A');await open({orderNo:'B'});reject(new Error('failure'));await pending
assert.equal(error.value,'','late selection failure must not paint current view')
pending=openByNo('A');release([{orderNo:'A'}]);await pending
assert.equal(item.value.orderNo,'A','current lookup must open its original')
assert.equal(visible.value,true)
console.log('actual staff selection ownership controls passed')
