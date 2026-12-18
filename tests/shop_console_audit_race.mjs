import assert from 'node:assert/strict'
import fs from 'node:fs'
import { createRequestScope } from '../yshop-drink-vue3/src/views/mall/order/cocoflash/desk/scope.mjs'
const source=fs.readFileSync(process.env.STAFF_DESK_SOURCE || 'yshop-drink-vue3/src/views/mall/order/cocoflash/desk/index.vue','utf8')
const start=source.indexOf('async function readAudit('), end=source.indexOf('\nasync function showOrder(',start)
assert(start>=0 && end>start, 'actual audit function must be available')
const code=source.slice(start,end).replace('ticket:number,no:string','ticket,no').replace('const result:any','const result')
const audit={value:[]},auditLoading={value:false},detailError={value:''},viewScope=createRequestScope()
let release
const request={get: ({params}) => params.orderNo==='ERR' ? Promise.reject(new Error('failure')) : params.orderNo==='A' ? new Promise(resolve=>{release=resolve}) : Promise.resolve([{reason:'B audit'}])}
const readAudit=new Function('request','root','audit','auditLoading','detailError','viewScope','msg', `${code};return readAudit`)(request,'/fixture',audit,auditLoading,detailError,viewScope,()=> 'read failed')
const a=viewScope.begin(), earlier=readAudit(a,'A')
const b=viewScope.begin();await readAudit(b,'B')
release([{reason:'foreign A audit'}]);await earlier
assert.deepEqual(audit.value,[{reason:'B audit'}], 'late A audit must not overwrite B audit')
assert.equal(detailError.value,'', 'late A must not set B error')
const first=viewScope.begin(), sameOrder=readAudit(first,'A')
const second=viewScope.begin();await readAudit(second,'B');release([{reason:'old session'}]);await sameOrder
assert.deepEqual(audit.value,[{reason:'B audit'}], 'a repeated selection must invalidate earlier generation')
const failed=viewScope.begin();await readAudit(failed,'ERR');assert.equal(detailError.value,'read failed','current audit failure must be visible');assert.equal(auditLoading.value,false,'failed audit must stop loading');assert.deepEqual(audit.value,[])
console.log('actual staff audit ownership controls passed')
