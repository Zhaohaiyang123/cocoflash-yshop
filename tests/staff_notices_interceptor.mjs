import assert from 'node:assert/strict'
import fs from 'node:fs'
import { createRequire } from 'node:module'
import { deskOwnsFeedback, deskRequestError } from '../yshop-drink-vue3/src/config/axios/staffDeskFeedback.mjs'
import { createRequestScope } from '../yshop-drink-vue3/src/views/mall/order/cocoflash/desk/scope.mjs'
const require=createRequire(import.meta.url)
const ts=require(require.resolve('typescript',{paths:['./yshop-drink-vue3']}))
const filename=process.env.STAFF_AXIOS_SOURCE || 'yshop-drink-vue3/src/config/axios/service.ts'
const original=fs.readFileSync(filename,'utf8')
function harness(enabled) {
 const events=[], handlers={};const callable=()=>Promise.resolve({data:{}})
 callable.interceptors={request:{use:(ok,bad)=>{handlers.request=ok;handlers.requestError=bad}},response:{use:(ok,bad)=>{handlers.response=ok;handlers.transport=bad}}}
 const axios={create:()=>callable,defaults:{headers:{common:{}}},post:()=>Promise.resolve({data:{data:{}}})}
 const message={error:x=>events.push(['message',x])}, notification={error:x=>events.push(['notification',x])}, messageBox={confirm:()=>{events.push(['login']);return new Promise(()=>{})}}
 const mocks={'axios':{__esModule:true,default:axios},'element-plus':{ElMessage:message,ElNotification:notification,ElMessageBox:messageBox},'qs':{__esModule:true,default:{stringify:()=>''}},'@/config/axios/config':{config:{result_code:200,base_url:'',request_timeout:1000}},'@/utils/auth':{getAccessToken:()=>'',getRefreshToken:()=>'',getTenantId:()=>'',removeToken:()=>{},setToken:()=>{}},'./errorCode':{__esModule:true,default:{default:'error'}},'@/router':{resetRouter:()=>{}},'@/hooks/web/useCache':{deleteUserCache:()=>{}},'./staffDeskFeedback.mjs':{deskOwnsFeedback,deskRequestError}}
 const source=original.replaceAll('import.meta.env.VITE_COCOFLASH_CATALOG',JSON.stringify(enabled?'true':'false')).replaceAll('import.meta.env.VITE_APP_TENANT_ENABLE',"'false'")
 const code=ts.transpileModule(source,{compilerOptions:{module:ts.ModuleKind.CommonJS,target:ts.ScriptTarget.ES2022,esModuleInterop:true}}).outputText
 const exports={};const i18n=()=>({t:key=>key});const win={location:{href:'http://fixture/'}}
 new Function('require','exports','useI18n','window',code)(id=>{if(!(id in mocks))throw Error('unexpected import '+id);return mocks[id]},exports,i18n,win)
 return {events,handlers,exports}
}
const {events,handlers}=harness(true), root='/order/cocoflash/desk/'
const config=path=>({url:root+path,staffDeskInline:true,headers:{},method:'GET'})
const response=(path,code,msg)=>handlers.response({data:{code,msg},config:config(path),request:{responseType:''}})
for(const [path,code,message] of [['audit',400,'订单不存在'],['search',500,'服务异常'],['retry',400,'原单补查正在进行'],['exceptions/assign',400,'待办不存在或已关闭']]) {
 const before=events.length
 const failure=await response(path,code,message).catch(e=>e)
 assert.equal(events.length,before,`desk ${path} must not publish a global notice`)
 assert.equal(failure.code,code,`desk ${path} must retain its local error code`)
 assert.ok(failure.displayMessage,`desk ${path} must provide local feedback`)
}
const active=await response('retry',400,'原单补查正在进行').catch(e=>e)
assert.equal(active.displayMessage,'原单补查正在进行','current action gets useful local reason')
const scope=createRequestScope(),old=scope.begin();scope.begin();let displayed=''
await response('audit',400,'订单不存在').catch(e=>{if(scope.owns(old))displayed=e.displayMessage})
assert.equal(displayed,'','old action cannot paint the current context')
assert.equal(events.length,0,'old business feedback cannot escape globally')
const network=await handlers.transport({config:config('audit'),message:'Network Error'}).catch(e=>e)
assert.match(network.displayMessage,/网络连接失败/);assert.equal(events.length,0,'scoped network failure stays local')
const oldNetwork=scope.begin();scope.begin();let oldNetworkDisplay=''
await handlers.transport({config:config('retry'),message:'Network Error'}).catch(e=>{if(scope.owns(oldNetwork))oldNetworkDisplay=e.displayMessage})
assert.equal(oldNetworkDisplay,'','old network failure must not paint current original')
assert.equal(events.length,0,'old network failure must not escape globally')
const special=await response('audit',901,'service failure').catch(e=>e)
assert.match(special.displayMessage,/资料暂不可查/);assert.equal(events.length,0,'scoped 901 must stay local')
const forbidden=await response('orders',403,'denied').catch(e=>e)
assert.equal(forbidden.code,403);assert.match(forbidden.displayMessage,/权限/)
const requestConfig=handlers.request(config('search'))
assert.equal(requestConfig.staffDeskInline,true);assert.equal(Object.keys(requestConfig.headers).some(k=>/staffDeskInline/i.test(k)),false,'local flag must never be sent as an HTTP header')
assert.equal(requestConfig.url.includes('staffDeskInline'),false,'local flag must not enter the URL')
// Exercise the real desk wrapper and the shared request adapter, not a reconstructed options object.
const transpile = file => ts.transpileModule(fs.readFileSync(file,'utf8'),{compilerOptions:{module:ts.ModuleKind.CommonJS,target:ts.ScriptTarget.ES2022,esModuleInterop:true}}).outputText
let sent
const coreExports={}
new Function('require','exports',transpile('yshop-drink-vue3/src/config/axios/index.ts'))(id=>id==='./service'?{service:async config=>{sent=config;return {data:'ok'}}}:id==='./config'?{config:{default_headers:'application/json'}}:(()=>{throw Error(id)})(),coreExports)
const deskExports={}
new Function('require','exports',transpile('yshop-drink-vue3/src/views/mall/order/cocoflash/desk/staffDeskRequest.ts'))(id=>id==='@/config/axios'?{__esModule:true,default:coreExports.default}:(()=>{throw Error(id)})(),deskExports)
assert.equal(await deskExports.default.get({url:root+'search',params:{value:'fixture'}}),'ok')
assert.equal(sent.staffDeskInline,true,'desk wrapper must register local feedback')
assert.deepEqual(sent.params,{value:'fixture'},'feedback marker must not enter request parameters')
assert.equal(Object.keys(sent.headers).some(k=>/staffDeskInline/i.test(k)),false,'adapter must not turn metadata into a header')

await handlers.response({data:{code:400,msg:'general failure'},config:{url:'/system/user/page',headers:{}},request:{responseType:''}}).catch(()=>{})
assert.equal(events.at(-1)[0],'notification','unrelated requests retain global business alerts')
await handlers.response({data:{code:400,msg:'bad login'},config:{url:'/system/auth/login',headers:{}},request:{responseType:''}}).catch(()=>{})
assert.equal(events.at(-1)[0],'notification','failed login must retain its ordinary alert')
await handlers.transport({config:{url:'/system/user/page'},message:'Network Error'}).catch(()=>{})
assert.equal(events.at(-1)[0],'message','unrelated network errors retain global alerts')
const upstream=harness(false);await upstream.handlers.response({data:{code:400,msg:'upstream'},config:config('audit'),request:{responseType:''}}).catch(()=>{})
assert.equal(upstream.events.at(-1)[0],'notification','upstream mode retains notifications')
const auth=harness(true);await auth.handlers.response({data:{code:401,msg:'expired'},config:config('audit'),request:{responseType:''}}).catch(()=>{})
assert.equal(auth.events[0][0],'login','application 401 must retain sign-in prompt')
const httpAuth=harness(true);await httpAuth.handlers.transport({config:config('audit'),response:{status:401},message:'Request failed with status code 401'}).catch(()=>{})
assert.equal(httpAuth.events[0][0],'login','HTTP 401 must retain sign-in prompt')
assert.equal(deskOwnsFeedback({url:'/system/user/page',staffDeskInline:true},true),false,'metadata alone must not silence other APIs')
console.log('staff scoped interceptor controls passed')
