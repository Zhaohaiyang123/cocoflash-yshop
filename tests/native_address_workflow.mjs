import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
const root=new URL('../yshop-drink-uniapp-vue3/',import.meta.url)
function setup(source,deps,exposed){const script=source.match(/<script setup>([\s\S]*?)<\/script>/)[1].replace(/import\s*\{[\s\S]*?\}\s*from\s*['"][^'"]+['"]/g,'').replace(/^import .*$/gm,'');return new Function(...Object.keys(deps),script+'\nreturn {'+exposed+'}')(...Object.values(deps))}
let scope='account-one', signed=true, saves=[], selected='', back=0, show, load, rows=[]
const refs={isLogin:{value:true},addresses:{value:[{id:'legacy'}]},store:{value:{}}}
const deps={ref:v=>({value:v}),computed:f=>({get value(){return f()}}),useMainStore:()=>({}),storeToRefs:()=>refs,catalogMode:true,token:()=>signed,cartScope:()=>scope,selectOwnAddress:id=>{selected=String(id)},onLoad:f=>{load=f},onShow:f=>{show=f},uni:{navigateBack:()=>{back++},navigateTo:()=>{},showModal:()=>{}},call:async(path,method,data)=>{if(path.startsWith('/address/list'))return structuredClone(rows);if(path==='/address/addAndEdit'){saves.push(structuredClone(data));return 1}throw Error('unexpected path')}}
const list=setup(await readFile(new URL('pages-user/address/address.vue',root),'utf8'),deps,'init,chooseAddress,localAddresses,localError')
await list.init();assert.equal(list.localAddresses.value.length,0)
rows=[{id:1,realName:'sample',phone:'123',address:'area',detail:'door'}];await list.init();assert.equal(list.localAddresses.value.length,1)
load({is_choose:'1'}); await list.chooseAddress(rows[0]);assert.equal(selected,'1');assert.equal(back,1)
signed=false;await list.init();assert.match(list.localError.value,/先登录/);assert.equal(list.localAddresses.value.length,0);signed=true
const form=setup(await readFile(new URL('pages-user/address/add.vue',root),'utf8'),deps,'save,form,localError');await load({});show();await form.save();assert.match(form.localError.value,/填写/);assert.equal(saves.length,0)
form.form.value={realName:'sample',phone:'123',address:'area street',detail:'door 1',isDefault:0};await form.save();assert.equal(saves[0].address,'area street');assert.equal(back,2)
const editing=setup(await readFile(new URL('pages-user/address/add.vue',root),'utf8'),deps,'save,form,localError');await load({id:'1'});show();assert.equal(editing.form.value.detail,'door');editing.form.value.detail='door 2';await editing.save();assert.equal(saves[1].id,1);assert.equal(saves[1].detail,'door 2')
scope='account-two';show();assert.equal(editing.form.value.detail,'');assert.match(editing.localError.value,/账号已变化/)
console.log('PASS: empty list, own selection, signed-out, missing fields, manual add, own edit and account switch (7 groups)')
let resolveOld;scope='account-one';const lateDeps={...deps,call:async path=>{if(path.startsWith('/address/list'))return scope==='account-one' ? new Promise(r=>{resolveOld=r}) : [];throw Error('unexpected path')}}
const lateList=setup(await readFile(new URL('pages-user/address/address.vue',root),'utf8'),lateDeps,'init,localAddresses,localError')
const pending=lateList.init();scope='account-two';resolveOld([{id:99,address:'other account'}]);await pending;assert.equal(lateList.localAddresses.value.length,0)
console.log('PASS: delayed address response from previous account is discarded (1 group)')
let selectionSource=await readFile(new URL('pages-cocoflash/address-selection.js',root),'utf8')
selectionSource=selectionSource.replace("import { cartScope } from './cart-store'",'const cartScope=()=>globalThis.addressScope')
const stored=new Map();globalThis.addressScope='origin:one';globalThis.uni={setStorageSync:(k,v)=>stored.set(k,v),getStorageSync:k=>stored.get(k),removeStorageSync:k=>stored.delete(k)}
const selection=await import('data:text/javascript;base64,'+Buffer.from(selectionSource).toString('base64'))
selection.selectOwnAddress(123);globalThis.addressScope='origin:two';assert.equal(selection.takeOwnAddress(),'');globalThis.addressScope='origin:one';assert.equal(selection.takeOwnAddress(),'123');assert.equal(selection.takeOwnAddress(),'')
console.log('PASS: chosen address is scoped to account and consumed once (1 group)')
scope='account-one'
const failingDeps={...deps,call:async(path,method)=>{if(path==='/address/addAndEdit')throw Error('保存失败，请重试');if(path.startsWith('/address/list'))return [];throw Error('unexpected path')}}
const failedForm=setup(await readFile(new URL('pages-user/address/add.vue',root),'utf8'),failingDeps,'save,form,localError');await load({});show();failedForm.form.value={realName:'sample',phone:'123',address:'area',detail:'door'};await failedForm.save();assert.equal(failedForm.form.value.detail,'door');assert.match(failedForm.localError.value,/保存失败/)
console.log('PASS: failed save shows reason and preserves typed fields (1 group)')
let delta, chosenCheckout=''
const checkoutDeps={...deps,selectOwnAddress:id=>{chosenCheckout=String(id)},uni:{...deps.uni,navigateBack:o=>{delta=o?.delta||1}}}
const checkoutForm=setup(await readFile(new URL('pages-user/address/add.vue',root),'utf8'),checkoutDeps,'save,form,localError')
await load({returnToCheckout:'1'});checkoutForm.form.value={realName:'sample',phone:'123',address:'area',detail:'door'};await checkoutForm.save()
assert.equal(chosenCheckout,'1');assert.equal(delta,2)
console.log('PASS: saved checkout address returns to original checkout with selected own address')
// A delayed old edit lookup cannot repaint a newer draft after two account switches.
let releaseEdit;scope='account-one'
const delayedEditDeps={...deps,call:async path=>{if(path.startsWith('/address/list'))return new Promise(r=>{releaseEdit=r});throw Error('unexpected path')}}
const delayedEdit=setup(await readFile(new URL('pages-user/address/add.vue',root),'utf8'),delayedEditDeps,'form,localError')
const loadingEdit=load({id:'1'});scope='account-two';show();scope='account-one';show();delayedEdit.form.value={realName:'new draft'};releaseEdit([{id:1,realName:'old response'}]);await loadingEdit;assert.equal(delayedEdit.form.value.realName,'new draft')
console.log('PASS: delayed address edit response cannot repaint a newer account draft')
