// Run against a separately exported, unchanged upstream address page.
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
const path=process.argv[2]
if(!path)throw new Error('Pass the separately exported upstream address.vue path')
const source=await readFile(path,'utf8')
const script=source.match(/<script setup>([\s\S]*?)<\/script>/)[1].replace(/import\s*\{[\s\S]*?\}\s*from\s*['"][^'"]+['"]/g,'').replace(/^import .*$/gm,'')
let legacySaved=null
const deps={ref:v=>({value:v}),computed:f=>({get value(){return f()}}),useMainStore:()=>({SET_ADDRESSES:data=>{legacySaved=data}}),storeToRefs:()=>({isLogin:{value:true},addresses:{value:[]},store:{value:{}}}),catalogMode:false,token:()=>true,cartScope:()=>'',selectOwnAddress:()=>{},onLoad:()=>{},onShow:()=>{},addressAll:async()=>[{id:42}]}
const vm=new Function(...Object.keys(deps),script+'\nreturn {init}')(...Object.values(deps))
await vm.init();assert.equal(legacySaved[0].id,42)
console.log('PASS: unchanged upstream address source retains original store path')
