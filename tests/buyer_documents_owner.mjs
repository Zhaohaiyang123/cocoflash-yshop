import fs from 'node:fs'
import vm from 'node:vm'
import assert from 'node:assert/strict'
const get=path=>fs.readFileSync('yshop-drink-uniapp-vue3/pages-cocoflash/'+path,'utf8')
const form=get('qualification.vue').split('<script setup>')[1].split('</script>')[0].replace(/^import .*$/gm,'')
const buyer=get('buyer-api.js').replace(/^import .*$/gm,'').replaceAll('export ','')
const wait=()=>new Promise(r=>setImmediate(r))
let passed=0,total=0
function test(v,label){console.log(v?'OK':'REFUTED',label);total++;if(v)passed++}
function harness() {
 const requests=[],uploads=[],downloads=[],records=new Map([['catalogTokenOrigin','SYNTHETIC'],['catalogAccessToken','USER-A'],['catalogMemberId',1]])
 let picker,sheet,opened=0
 const uni={getStorageSync:k=>records.get(k),setStorageSync:(k,v)=>records.set(k,v),removeStorageSync:k=>records.delete(k),request:r=>requests.push(r),uploadFile:r=>uploads.push(r),downloadFile:r=>downloads.push(r),previewImage:r=>{opened++;r.success()},openDocument:r=>{opened++;r.success()},showActionSheet:r=>sheet=r,chooseImage:r=>picker=r,navigateBack(){}}
 const env=vm.createContext({ref:value=>({value}), computed: f=>({get value(){return f()}}),onShow:fn=>{},uni,wx:{chooseMessageFile:r=>picker=r},catalogApiBase:'SYNTHETIC/app-api',localApiOrigin:()=> 'SYNTHETIC',scopedToken:(base,origin,t)=>t||''})
 vm.runInContext(buyer+'\n'+form+'\nObject.assign(globalThis,{token,refresh,edit,cancel,chooseProof,submit,showProof,record,effective,editing,form,busy,error,canEdit})',env)
 function complete(r,data){assert.ok(r);r.success({data:{code:0,data},statusCode:200})}
 const cold={businessName:'example',state:'NEEDS',version:2,proofId:'EXAMPLE-PROOF'}
 async function start(){const p=env.refresh();complete(requests.shift(),cold);await wait();complete(requests.shift(),{state:'NEEDS'});await p;assert.equal(env.record.value.version,2)}
 function begin(){env.chooseProof();sheet.success({tapIndex:0});picker.success({tempFilePaths:['EXAMPLE-PATH']});assert(uploads.length===1)}
 return {env,requests,uploads,downloads,records,start,begin,complete,cold,opened:()=>opened}
}
for (const data of [{statusCode:200,data:'{"code":401}'},{statusCode:401},{statusCode:401,data:'null'},{statusCode:200,data:'null'},{statusCode:200,data:'{"code":0}'},{statusCode:200,data:'{"code":0,"data":{}}'}]) {
 const {env:e,uploads,start,begin}=harness();await start();e.edit();begin()
 let threw=false
 try{uploads.shift().success(data)}catch(err){threw=true}
 await wait()
 const unauth=data.statusCode===401||data.data?.includes('401')
 test(!threw&&!e.busy.value&&(unauth?(!e.token()&&!e.editing.value&&!e.record.value&&!e.form.value?.proofId):(!!e.error.value&&e.form.value?.proofId==='EXAMPLE-PROOF')),'upload settles with correct owner and kept or cleared proof '+JSON.stringify(data))
}
{
 const {env:e,requests:q,start,complete,cold}=harness();await start();e.edit();const sending=e.submit();const confirm=q.shift();const loading=e.refresh();const stale=q.shift()
 complete(confirm,{...cold,version:3,state:'PENDING'});await sending
 if(stale){complete(stale,cold);await wait();if(q.length)complete(q.shift(),{state:'NEEDS'})}
 await loading
 console.log('OBS submitted V3 then late GET',e.record.value?.version,e.record.value?.state,e.canEdit.value)
 test(e.record.value?.version===3&&e.record.value?.state==='PENDING'&&!e.canEdit.value&&!e.busy.value,'older GET cannot supersede successful application')
}
{
 const {env:e,requests:q,start,complete,cold,records}=harness();await start();records.delete('catalogAccessToken');await e.refresh();test(!e.record.value&&!e.form.value.proofId&&!e.canEdit.value,'signed out member cannot start application')
}
console.log('TOTAL',passed,total);process.exitCode=passed===total?0:1
