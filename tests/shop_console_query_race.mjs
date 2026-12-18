import assert from 'node:assert/strict'
import fs from 'node:fs'
import { createRequestScope } from '../yshop-drink-vue3/src/views/mall/order/cocoflash/desk/scope.mjs'
const source=fs.readFileSync(process.env.STAFF_DESK_SOURCE || 'yshop-drink-vue3/src/views/mall/order/cocoflash/desk/index.vue','utf8')
function extract(start,end){const a=source.indexOf(start),b=source.indexOf(end,a);assert(a>=0 && b>a,`function ${start} missing`);return source.slice(a,b).replaceAll(':any','').replace('next:boolean','next')}
const code=extract('async function list()','\nwatch([kind,query]')+'\n'+extract('async function trace(','\nwatch(lot,')+'\n'+extract('async function loadIssues()','\nonBeforeUnmount(')
const ref=v=>({value:v}),rows=ref([]),page=ref(1),total=ref(0),listMode=ref(true),loading=ref(false),error=ref(''),orderStatus=ref(''),visible=ref(false),kind=ref('MALL'),query=ref(''),lot=ref('OLD'),lotResult=ref(null),lotError=ref(''),lotLoading=ref(false),issues=ref([]),issuePage=ref(1),issueStatus=ref('')
const orderScope=createRequestScope(),traceScope=createRequestScope(),issueScope=createRequestScope(),viewScope=createRequestScope(),clearView=()=>{}, denied=()=>false,msg=()=> 'failed';let resolveList,resolveTrace,resolveIssue
const request={get:({url,params})=>{if(url.endsWith('/orders') && params.page===4)return Promise.resolve({items:[],total:0});if(url.endsWith('/orders') && params.page===3)return Promise.reject(new Error('failure'));if(url.endsWith('/orders'))return params.page===1?new Promise(r=>resolveList=r):Promise.resolve({items:['new page'],total:21});if(url.endsWith('/trace') && params.lot==='FAIL')return Promise.reject(new Error('failure'));if(url.endsWith('/trace'))return params.lot==='OLD'?new Promise(r=>resolveTrace=r):Promise.resolve({lot:'NEW',orders:[]});if(url.endsWith('/operations/exceptions'))return params.page===1?new Promise(r=>resolveIssue=r):Promise.resolve(['new issue page']);throw Error('unexpected')}}
const {list,trace,loadIssues}=new Function('canQuery','request','root','rows','page','total','listMode','loading','error','orderStatus','visible','kind','query','lot','lotResult','lotError','lotLoading','issues','issuePage','issueStatus','orderScope','traceScope','issueScope','viewScope','clearView','denied','msg',`${code};return {list,trace,loadIssues}`)(true,request,'/fixture',rows,page,total,listMode,loading,error,orderStatus,visible,kind,query,lot,lotResult,lotError,lotLoading,issues,issuePage,issueStatus,orderScope,traceScope,issueScope,viewScope,clearView,denied,msg)
let old=list();page.value=2;await list();resolveList({items:['old page'],total:1});await old
assert.deepEqual(rows.value,['new page'],'late list must not replace newer page');assert.equal(total.value,21)
old=trace(false);lot.value='NEW';await trace(false);resolveTrace({lot:'OLD',orders:[]});await old
assert.equal(lotResult.value.lot,'NEW','late trace must not replace newer lot')
old=loadIssues();issuePage.value=2;await loadIssues();resolveIssue(['old issue page']);await old
assert.deepEqual(issues.value,['new issue page'],'late issues must not replace newer page')
assert.equal(issueStatus.value,'ready');assert.equal(lotLoading.value,false);assert.equal(loading.value,false)
page.value=3;await list();assert.equal(orderStatus.value,'error','list failure must be distinct from an empty result');assert.deepEqual(rows.value,[])
page.value=4;await list();assert.equal(orderStatus.value,'ready','successful empty list must be distinct from failure');assert.deepEqual(rows.value,[])
lot.value='FAIL';await trace(false);assert.equal(lotError.value,'failed','trace failure must be shown');assert.equal(lotResult.value,null)
console.log('actual staff query ownership controls passed')
