import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
const root=new URL('../yshop-drink-uniapp-vue3/',import.meta.url)
const approved='https://store.example.test/app-api'
let logic=await readFile(new URL('components/cocoflash/catalog-logic.mjs',root),'utf8')
logic=logic.replace("import.meta.env?.VITE_COCOFLASH_HTTPS_BASE || ''",JSON.stringify(approved))
const logicUrl='data:text/javascript;base64,'+Buffer.from(logic).toString('base64')
let apiSource=await readFile(new URL('pages-cocoflash/buyer-api.js',root),'utf8')
apiSource=apiSource.replace("import { catalogApiBase } from '@/components/cocoflash/mode'",`const catalogApiBase=${JSON.stringify(approved)}`).replace("from '@/components/cocoflash/catalog-logic.mjs'",`from '${logicUrl}'`)
const saved=new Map(), requests=[]
globalThis.uni={getStorageSync:k=>saved.get(k),setStorageSync:(k,v)=>saved.set(k,v),removeStorageSync:k=>saved.delete(k),request:o=>{requests.push(o);o.success({statusCode:200,data:{code:0,data:{userId:42,accessToken:'synthetic-token'}}})}}
const api=await import('data:text/javascript;base64,'+Buffer.from(apiSource).toString('base64'))
await assert.rejects(api.login('synthetic','synthetic'),/本机/);assert.equal(requests.length,0)
await assert.rejects(api.wechatLogin('', 'login'),/授权/);assert.equal(requests.length,0)
await api.wechatLogin('phone-code','login-code')
assert.equal(requests[0].url,approved+'/member/auth/weixin-mini-app-login')
assert.deepEqual(requests[0].data,{phoneCode:'phone-code',loginCode:'login-code'})
assert.equal(api.token(),'synthetic-token')
uni.request=o=>o.success({statusCode:200,data:{code:409,msg:'账号绑定冲突'}})
await assert.rejects(api.wechatLogin('phone-code-2','login-code-2'),/绑定冲突/)
assert.equal(api.token(),'synthetic-token');assert.equal(saved.get('catalogMemberId'),42)

let source=await readFile(new URL('pages-cocoflash/account.vue',root),'utf8')
const script=source.match(/<script setup>([\s\S]*?)<\/script>/)[1].replace(/^import .*$/gm,'')
let calls=0, loginMode='fail'
const deps={ref:v=>({value:v}),onMounted:()=>{},onShow:()=>{},catalogApiBase:approved,localApiOrigin:()=> 'https://store.example.test',isLocalApi:()=>false,call:async()=>({role:'RETAIL',state:'NONE'}),clearSession:()=>{},login:()=>{},token:()=>'',wechatLogin:async()=>{calls++},defineExpose:()=>{},getCurrentPages:()=>[{}],uni:{login:o=>loginMode==='fail'?o.fail(new Error('cancelled')):o.success({code:'login-code'}),navigateBack:()=>{}}}
const vm=new Function(...Object.keys(deps),script+'\nreturn {onPhone,error,busy}')(...Object.values(deps))
await vm.onPhone({detail:{errMsg:'deny'}});assert.match(vm.error.value,/未授权/);assert.equal(calls,0)
await vm.onPhone({detail:{code:'phone'}});assert.equal(calls,0);assert.equal(vm.busy.value,false)
loginMode='ok';await vm.onPhone({detail:{code:'phone'}});assert.equal(calls,1)
console.log('PASS: HTTPS allowlist, local-login denial, phone refusal, login failure, and mocked WeChat code exchange')

let active='old-token', releaseOld
const expiryDeps={...deps,token:()=>active,call:async path=>{if(path.endsWith('/application/mine')){active='';throw Error('expired')}return {role:'RETAIL',state:'NONE'}}}
const expired=new Function(...Object.keys(expiryDeps),script+'\nreturn {refresh,signed,summary,identity}')(...Object.values(expiryDeps))
await expired.refresh();assert.equal(expired.signed.value,false);assert.equal(expired.summary.value,'');assert.equal(expired.identity.value,'身份待核实')
active='old-token'
const raceDeps={...deps,token:()=>active,call:async path=>{if(path.endsWith('/application/mine') && active==='old-token')return new Promise(resolve=>{releaseOld=resolve});return path.endsWith('/buyer')?{role:'STORE',state:'APPROVED'}:{state:'APPROVED'}}}
const race=new Function(...Object.keys(raceDeps),script+'\nreturn {refresh,signed,identity}')(...Object.values(raceDeps))
const old=race.refresh();active='new-token';await race.refresh();releaseOld({state:'EXPIRED'});await old
assert.equal(race.identity.value,'眼镜店');assert.equal(race.signed.value,true)
console.log('PASS: expired session returns signed-out layout and old account reply is discarded')
