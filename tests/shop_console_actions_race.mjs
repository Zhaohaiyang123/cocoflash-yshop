import assert from 'node:assert/strict'
import fs from 'node:fs'
import { createRequestScope } from '../yshop-drink-vue3/src/views/mall/order/cocoflash/desk/scope.mjs'
const source=fs.readFileSync(process.env.STAFF_DESK_SOURCE || 'yshop-drink-vue3/src/views/mall/order/cocoflash/desk/index.vue','utf8')
const start=source.indexOf('async function retry()'), end=source.indexOf('\nasync function loadIssues()',start)
assert(start>=0 && end>start,'actual action functions must be available')
const code=source.slice(start,end).replaceAll(':any','')
const item={value:{orderNo:'A',shipment:null}}, selectedIssue={value:{orderNo:'A',kind:'K',issueKey:'I'}}, reason={value:'why'},saving={value:false},detailError={value:''},audit={value:[]},auditLoading={value:false},shipmentRefreshStatus={value:'idle'},shipmentRefreshMessage={value:''}, viewScope=createRequestScope()
let resolvePost, rejectPost, deferred=true, failNow=false, calls=[]
const request={post:({url,data})=>{calls.push(['POST',url,data]);return deferred?new Promise((resolve,reject)=>{resolvePost=resolve;rejectPost=reject}):failNow?Promise.reject(new Error('failure')):Promise.resolve({state:'OK',reason:'done'})},get:({url,params})=>{calls.push(['GET',url,params]);return Promise.resolve([{orderNo:params.value,shipment:null}])}}
const refresh={invalidate(){}}, readAudit=async(ticket,no)=>{calls.push(['AUDIT',no]);return true},loadIssues=async()=>{calls.push(['ISSUES'])}
const actions=new Function('request','root','item','selectedIssue','reason','saving','detailError','audit','auditLoading','shipmentRefreshStatus','shipmentRefreshMessage','viewScope','shipmentRefresh','readAudit','loadIssues','keepShipmentEvidence','stateLabel','safeReason','msg',`${code};return {retry,assign}`)(request,'/fixture',item,selectedIssue,reason,saving,detailError,audit,auditLoading,shipmentRefreshStatus,shipmentRefreshMessage,viewScope,refresh,readAudit,loadIssues,(_a,b)=>b,x=>x,x=>x,()=> 'failed')
let pending=actions.retry();assert.equal(calls[0][2].orderNo,'A')
viewScope.begin();item.value={orderNo:'B',shipment:null};saving.value=false;detailError.value='';resolvePost({state:'OK',reason:'A result'});await pending
assert.equal(item.value.orderNo,'B','late retry must not replace selected order')
assert.equal(detailError.value,'','late retry must not display old result')
assert.equal(calls.length,1,'late retry must not perform follow-up reads')
calls=[];item.value={orderNo:'A',shipment:null};selectedIssue.value={orderNo:'A',kind:'K',issueKey:'I'};pending=actions.assign();assert.equal(calls[0][2].orderNo,'A')
viewScope.begin();item.value={orderNo:'B',shipment:null};saving.value=false;detailError.value='';resolvePost({});await pending
assert.equal(detailError.value,'','late assignment must not display old result')
assert.equal(calls.length,1,'late assignment must not request any audit')
calls=[];item.value={orderNo:'A',shipment:null};saving.value=false;pending=actions.retry();viewScope.begin();item.value={orderNo:'B',shipment:null};saving.value=false;detailError.value='';rejectPost(new Error('fail'));await pending
assert.equal(detailError.value,'','late failure must not display on new order')
calls=[];item.value={orderNo:'A',shipment:null};selectedIssue.value={orderNo:'A',kind:'K',issueKey:'I'};saving.value=false;deferred=false;await actions.retry()
assert.equal(item.value.orderNo,'A');assert.ok(calls.some(x=>x[0]==='AUDIT' && x[1]==='A'),'same-order retry must refresh its audit')
calls=[];await actions.assign();assert.equal(detailError.value,'已记录处理人');assert.ok(calls.some(x=>x[0]==='AUDIT' && x[1]==='A'),'same-order assignment must refresh its audit')
failNow=true;calls=[];await actions.retry();assert.equal(detailError.value,'failed','same-order failure must be visible');assert.equal(saving.value,false,'failure must release busy state')
console.log('actual staff action ownership controls passed')
