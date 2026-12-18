import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import vm from 'node:vm'
const root='yshop-drink-uniapp-vue3/pages-cocoflash/'
const script=readFileSync(root+'qualification.vue','utf8').split('<script setup>')[1].split('</script>')[0].replace(/^import .*$/gm,'')
function setup(){
 let scope='A', requests=[], uploads=[], sheet, picker
 const ref=value=>({value}), computed=fn=>({get value(){return fn()}})
 const context={ref,computed,onShow:()=>{},token:()=>scope,call:(...args)=>new Promise((resolve,reject)=>requests.push({args,resolve,reject})),upload:()=>new Promise((resolve,reject)=>uploads.push({resolve,reject})),viewProof:async()=>{},uni:{showActionSheet:o=>sheet=o,chooseImage:o=>picker=o,navigateBack:()=>{}},wx:{chooseMessageFile:o=>picker=o}}
 vm.createContext(context); vm.runInContext(script+'\nObject.assign(globalThis,{refresh,edit,cancel,chooseProof,submit,record,editing,form,busy,error})',context)
 return {c:context,requests,uploads,setScope:s=>scope=s,sheet:()=>sheet,picker:()=>picker}
}
async function load(t){const p=t.c.refresh(); t.requests.shift().resolve({businessName:'private',state:'NEEDS',version:2}); await new Promise(setImmediate); t.requests.shift().resolve({state:'NEEDS',version:2}); await p}
for(const outcome of ['success','failure']){
 const t=setup(); await load(t); t.c.edit(); t.c.chooseProof(); t.sheet().success({tapIndex:0}); t.picker().success({tempFilePaths:['file']}); assert.equal(t.c.busy.value,true)
 const refresh=t.c.refresh(); t.requests.shift().resolve({state:'NEEDS',version:2}); await new Promise(setImmediate); t.requests.shift().resolve({state:'NEEDS',version:2}); await refresh
 if(outcome==='success') t.uploads.shift().resolve('proof'); else t.uploads.shift().reject(Error('upload failed'))
 await new Promise(setImmediate); assert.equal(t.c.busy.value,false); assert.equal(t.c.form.value.proofId,outcome==='success'?'proof':undefined)
}
{
 const t=setup(); await load(t); t.c.edit(); t.c.chooseProof(); t.setScope('B'); t.sheet().success({tapIndex:0}); assert.equal(t.uploads.length,0); assert.equal(t.c.editing.value,false); assert.equal(t.c.record.value,null)
}
{
 const t=setup(); await load(t); t.c.edit(); t.c.chooseProof(); t.sheet().success({tapIndex:0}); t.picker().success({tempFilePaths:['file']}); t.c.cancel(); t.c.edit(); t.uploads.shift().resolve('old'); await new Promise(setImmediate); assert.equal(t.c.form.value.proofId,undefined); assert.equal(t.c.busy.value,false)
}
{
 const t=setup(); await load(t); t.c.edit(); const p=t.c.submit(); const req=t.requests.shift(); const refresh=t.c.refresh(); t.requests.shift().resolve({state:'NEEDS',version:2}); await new Promise(setImmediate); t.requests.shift().resolve({state:'NEEDS',version:2}); await refresh; req.reject(Error('failed')); await p; assert.equal(t.c.busy.value,false); assert.match(t.c.error.value,/failed/); const retry=t.c.submit(); t.requests.shift().resolve({state:'PENDING',version:3}); await retry; assert.equal(t.c.editing.value,false)
}
{
 const t=setup(); await load(t); t.c.edit(); const first=t.c.submit(); const post=t.requests.shift(); t.c.cancel(); t.c.edit(); await t.c.submit(); assert.equal(t.requests.length,0,'cancel must not permit duplicate POST'); post.resolve({state:'PENDING',version:3}); await first; assert.equal(t.c.record.value.version,3)
}
{
 const t=setup(); await load(t); t.c.edit(); const first=t.c.submit(); const post=t.requests.shift(); const stale=t.c.refresh(); const old=t.requests.shift(); const lost=Error('lost'); lost.uncertain=true; post.reject(lost); await first; old.resolve({state:'NEEDS',version:2}); await stale; assert.equal(t.requests.length,0,'stale refresh must not continue'); await t.c.submit(); assert.equal(t.requests.length,0,'uncertain result must be rechecked');
 const refresh=t.c.refresh(); t.requests.shift().resolve({state:'NEEDS',version:2}); await new Promise(setImmediate); t.requests.shift().resolve({state:'NEEDS'}); await refresh; const retry=t.c.submit(); t.requests.shift().resolve({state:'PENDING',version:3}); await retry; assert.equal(t.c.record.value.version,3)
}
console.log('PASS: same-account refresh, failed retry, switched picker, cancelled late upload, submit refresh')
