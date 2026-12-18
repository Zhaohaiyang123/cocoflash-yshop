import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { runInNewContext } from 'node:vm'
import * as format from '../../yshop-drink-vue3/src/views/mall/order/cocoflash/afterSales/format.mjs'
import * as decision from '../../yshop-drink-vue3/src/views/mall/order/cocoflash/afterSales/decision.mjs'
const require = createRequire(new URL('../../yshop-drink-vue3/package.json', import.meta.url))
const ts = require('typescript'), { parse, compileTemplate } = require('vue/compiler-sfc')
const vue = readFileSync(new URL('../../yshop-drink-vue3/src/views/mall/order/cocoflash/afterSales/index.vue', import.meta.url), 'utf8')
const parsed = parse(vue); assert.deepEqual(parsed.errors, [])
const compiled = compileTemplate({ source: parsed.descriptor.template.content, filename:'index.vue', id:'desk' })
assert.deepEqual(compiled.errors, [])
const source = parsed.descriptor.scriptSetup.content + '\nexports.api = { open, load, refresh, review, resolveReceipt, confirmRefund, allowed, item, amount, reason, address, receiptAmount, receiptReason, blocked, queueState, heldReference, verifySignature, signatureParcel, signatureDate, signatureProof, signatureReason, detailError, nextStep }'
const code = ts.transpileModule(source, { compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 } }).outputText
const storage = () => { const values = new Map(); return { getItem: k => values.get(k) || null, setItem: (k,v) => values.set(k,v), removeItem: k => values.delete(k), values } }
const tick = () => new Promise(resolve => setTimeout(resolve, 0))
const deferred = () => { let resolve; const promise = new Promise(r => resolve = r); return {promise,resolve} }
function harness(shared = storage(), permissions = ['*:*:*']) {
  const env = { current:null, page:[], calls:[], confirm:async()=>{}, getDetail:null, getPage:null, post:null, closed:0 }
  const context = { exports:{}, structuredClone, sessionStorage:shared, toRaw:x=>x, ref:value=>({value}), computed:fn=>({get value(){return fn()}}), watch(){}, onMounted(){}, onBeforeUnmount(){}, require:name=>{
    if(name==='./format.mjs') return format
    if(name==='./decision.mjs') return decision
    if(name==='@/hooks/web/useCache') return {CACHE_KEY:{USER:'user'},useCache:()=>({wsCache:{get:()=>({permissions})}})}
    if(name==='element-plus') return {ElMessageBox:{confirm:(...args)=>env.confirm(...args),close:()=>env.closed++}}
    if(name==='../desk/staffDeskRequest') return {default:{get:async arg=>arg.url.endsWith('/page') ? (env.getPage ? env.getPage() : {list:env.page,total:env.page.length}) : (env.getDetail ? env.getDetail(arg) : env.current),post:async arg=>{env.calls.push(arg); return env.post ? env.post(arg) : env.current}}}
    throw Error(name)
  }}
  runInNewContext(code, context); return {ui:context.exports.api, env, shared}
}
const make = (version, actions=['CHECK'], extra={}, id='A') => ({orderNo:'O'+id,afterSaleNo:id,reservedFen:1800,approvedFen:1800,receiptHash:'hash',warehouseReceiptItems:[{lineId:'L',parcelId:'P',lot:'x',boxes:1}],decision:{version,status:'READY',statusText:'待处理',refundText:'待核实',refundNo:'R'+id,amountFen:1800,reason:null,actions,receiptEventId:null,...extra}})
const full = ['REVIEW_DECLINE','REVIEW_RETURN','REVIEW_REFUND','RESOLVE','REFUND','CHECK']
{
 const {ui,env}=harness(); env.current=make('1',full); await ui.open(env.current)
 ui.reason.value='原因'; ui.amount.value='18.00'; ui.address.value='地址'; ui.review('RETURN_REFUND'); await tick()
 assert.equal(env.calls.at(-1).data.decisionVersion,'1'); assert.equal(env.calls.at(-1).data.decision,'RETURN_REFUND')
 ui.receiptAmount.value='18.00'; ui.receiptReason.value='核对'; ui.resolveReceipt(); await tick(); assert.ok(env.calls.at(-1).url.endsWith('/resolve'))
 ui.confirmRefund(); await tick(); const body=env.calls.at(-1).data
 assert.ok(env.calls.at(-1).url.endsWith('/refund')); assert.equal(body.approvedFen,1800); assert.equal(body.decisionVersion,'1'); assert.equal(body.afterSaleNo,'A')
}
{
 const {ui,env}=harness(); env.current=make('1',['CHECK']); await ui.open(env.current)
 ui.reason.value='原因'; ui.amount.value='18.00'; ui.review('REFUND_ONLY'); ui.confirmRefund(); await tick(); assert.equal(env.calls.length,0)
}
{
 const {ui,env}=harness(); env.current=make('1',full); await ui.open(env.current); env.post=async()=>{throw Error('lost')}
 ui.confirmRefund(); await tick(); assert.equal(ui.blocked.value,true); const count=env.calls.length
 ui.reason.value='原因'; ui.amount.value='18.00'; ui.review('REFUND_ONLY'); ui.confirmRefund(); await tick(); assert.equal(env.calls.length,count)
}
{
 const {ui,env}=harness(); env.current=make('1',full); await ui.open(env.current)
 env.confirm=async()=>{env.current=make('2',['CHECK'],{status:'VERIFY',statusText:'待核实'}); env.page=[env.current]; await ui.load()}
 ui.confirmRefund(); await tick(); assert.equal(env.calls.length,0); assert.equal(ui.allowed('REFUND'),false); assert.ok(env.closed>0)
}
for (const number of ['RA',null]) {
 const {ui,env}=harness(); const paid=make('1',[],{status:'SUCCESS',statusText:'已退款'}), newer=make('2',['CHECK'],{status:'VERIFY',statusText:'待核实',refundNo:number}), b=make('1',['REFUND'],{},'B')
 env.current=paid; await ui.open(paid); env.current=b; await ui.open(b); assert.equal(ui.allowed('REFUND'),true)
 env.page=[newer,b]; await ui.load(); assert.equal(ui.allowed('REFUND'),true,'B remains independent')
 env.current=paid; await ui.open(paid); assert.equal(ui.allowed('REFUND'),false); assert.equal(ui.queueState(paid),'待核实'); assert.equal(ui.heldReference(paid),'RA')
}
{
 const {ui,env}=harness(); const a=make('1',['CHECK']), latest=make('3',['CHECK'],{status:'VERIFY',statusText:'待核实'}), older=make('2',['CHECK'])
 env.current=a; await ui.open(a); const late=deferred(); env.getPage=()=>late.promise; const first=ui.load(); env.getPage=null; env.page=[latest]; await ui.load(); late.resolve({list:[older],total:1}); await first
 assert.equal(ui.queueState(a),'待核实')
}
{
 const shared=storage(), first=harness(shared); first.env.current=make('1',full); await first.ui.open(first.env.current)
 first.env.post=async()=>{throw Error('lost')}; first.ui.confirmRefund(); await tick()
 const reopened=harness(shared); reopened.env.current=make('1',full); await reopened.ui.open(reopened.env.current); assert.equal(reopened.ui.blocked.value,true)
 await reopened.ui.refresh(); assert.equal(reopened.ui.blocked.value,false); assert.equal(reopened.ui.allowed('REFUND'),true)
 assert.ok(![...shared.values.values()].join('').includes('1800'))
}
for (const failure of ['refresh', 'detail', 'older']) {
 const {ui,env}=harness(); env.current=make('2',full); await ui.open(env.current)
 if (failure === 'refresh') { env.post=async()=>{throw Error('network')}; await ui.refresh() }
 else { env.getDetail=async()=>{ if (failure === 'detail') throw Error('network'); return make('1',full) }; ui.confirmRefund(); await tick() }
 assert.equal(ui.blocked.value,true, failure + ' must hold actions')
 assert.equal(ui.allowed('REFUND'),false)
 env.getDetail=null; env.post=null; await ui.refresh(); assert.equal(ui.blocked.value,false, failure + ' recovery')
}
{
 const {ui,env}=harness(); env.current=make('1',full); await ui.open(env.current); env.confirm=async()=>{throw 'cancel'}
 ui.confirmRefund(); await tick(); assert.equal(ui.blocked.value,false); assert.equal(env.calls.length,0)
}
{
 const {ui,env}=harness(); env.current=make('1',full,{receiptEventId:'7'}); env.current.simulated=true; env.current.events=[{eventId:'7',receiptBoxes:2},{eventId:'8',receiptBoxes:9}]
 let message=''; env.confirm=async text=>{message=text; throw 'cancel'}
 await ui.open(env.current); ui.confirmRefund(); await tick()
 assert.ok(message.includes('本机模拟，不会退真钱')); assert.ok(message.includes('当前核实收货 2 盒')); assert.ok(!message.includes('9 盒'))
 assert.ok(message.includes('售后号 A')); assert.ok(message.includes('原退款号 RA')); assert.ok(message.includes('¥18.00'))
}
{
 const {ui,env}=harness(); const pending=make('1',['CHECK','VERIFY_SIGNATURE'],{status:'VERIFY',refundNo:null}); pending.signatureChecks=[{parcelId:'P',status:'PENDING'}]; env.current=pending; await ui.open(pending)
 ui.verifySignature(); await tick(); assert.equal(env.calls.length,0); assert.match(ui.detailError.value,/请选择/)
 ui.signatureParcel.value='P'; ui.signatureDate.value='2027-02-30'; ui.signatureProof.value='OTHER'; ui.signatureReason.value='核实记录'; ui.verifySignature(); await tick(); assert.equal(env.calls.length,0)
 ui.signatureDate.value='2027-03-03'; env.post=async()=>{throw Error('lost')}; ui.verifySignature(); await tick(); assert.equal(env.calls.length,1); assert.equal(env.calls[0].data.parcelId,'P'); assert.equal(env.calls[0].data.decisionVersion,'1'); assert.equal(ui.blocked.value,true)
 ui.verifySignature(); await tick(); assert.equal(env.calls.length,1,'uncertain result must not be submitted twice')
}
{
 const {ui,env}=harness(); const pending=make('1',['CHECK','VERIFY_SIGNATURE'],{status:'VERIFY',refundNo:null}); pending.signatureChecks=[{parcelId:'P',status:'PENDING'}]; env.current=pending; await ui.open(pending)
 ui.signatureParcel.value='P'; ui.signatureDate.value='2027-03-03'; ui.signatureProof.value='DELIVERY_RECORD'; ui.signatureReason.value='物流记录'; env.current=make('2',['CHECK'],{status:'VERIFY',refundNo:null}); env.current.signatureChecks=[{parcelId:'P',status:'EXPIRED'}]; ui.verifySignature(); await tick(); assert.equal(env.calls.length,0,'changed version and action must prevent stale submission'); assert.equal(ui.allowed('VERIFY_SIGNATURE'),false)
}
{
 const {ui,env}=harness(); const pending=make('1',['CHECK','VERIFY_SIGNATURE'],{status:'VERIFY',refundNo:null}); pending.signatureChecks=[{parcelId:'P',status:'PENDING'}]; env.current=pending; await ui.open(pending)
 ui.signatureParcel.value='P'; ui.signatureDate.value='2027-03-03'; ui.signatureProof.value='RECIPIENT_CONFIRMATION'; ui.signatureReason.value='客户确认'; env.post=async()=>{const result=make('2',['CHECK'],{status:'VERIFY',refundNo:null}); result.signatureChecks=[{parcelId:'P',status:'EXPIRED'}]; return result}; ui.verifySignature(); await tick()
 assert.equal(env.calls.length,1); assert.deepEqual(JSON.parse(JSON.stringify(env.calls[0].data)),{orderNo:'OA',afterSaleNo:'A',parcelId:'P',signedDate:'2027-03-03',proofType:'RECIPIENT_CONFIRMATION',reason:'客户确认',decisionVersion:'1'}); assert.equal(ui.allowed('VERIFY_SIGNATURE'),false); assert.equal(ui.item.value.signatureChecks[0].status,'EXPIRED')
}
{
 const {ui,env}=harness(); const pending=make('1',['CHECK','VERIFY_SIGNATURE'],{status:'VERIFY',refundNo:'RA'}); pending.signatureChecks=[{parcelId:'P',status:'PENDING'}]; env.current=pending; await ui.open(pending); assert.match(ui.nextStep(ui.item.value),/缺少签收日期/)
 const expired=make('2',['REVIEW_DECLINE'],{status:'PENDING_REVIEW',refundNo:'RA'}); expired.signatureChecks=[{parcelId:'P',status:'EXPIRED'}]; env.current=expired; await ui.open(expired); assert.match(ui.nextStep(ui.item.value),/仅可拒绝/)
 const payment=make('3',['CHECK'],{status:'VERIFY',refundNo:'RA'}); payment.signatureChecks=[{parcelId:'P',status:'IN_TIME'}]; env.current=payment; await ui.open(payment); assert.match(ui.nextStep(ui.item.value),/原退款号/)
 const waiting=make('4',['CHECK'],{status:'AWAIT_RETURN',refundNo:'RA'}); env.current=waiting; await ui.open(waiting); assert.match(ui.nextStep(ui.item.value),/规格或批次/)
}
{
 const {ui,env}=harness(storage(),['cocoflash:after-sale:query'])
 for (const [version,status,statusText,expected] of [
   ['1','PENDING','已受理，待核实签收',/待核实签收/],
   ['2','EXPIRED','已超过原订单申请期限，等待客服处理',/已超过原订单申请期限/]
 ]) {
   env.current=make(version,['CHECK'],{status:'VERIFY',statusText,refundText:'尚未发起退款'})
   env.current.signatureChecks=[{parcelId:'P',status}]; await ui.open(env.current)
   const message=ui.nextStep(ui.item.value)
   assert.match(message,expected); assert.doesNotMatch(message,/原退款号|核对支付/)
   for (const action of ['VERIFY_SIGNATURE','REVIEW_DECLINE','REFUND']) assert.equal(ui.allowed(action),false)
 }
 env.current=make('3',['CHECK'],{status:'VERIFY',reason:'原订单或签收资料待核实',refundText:'退款资料待核实'})
 await ui.open(env.current); assert.match(ui.nextStep(ui.item.value),/原订单或签收资料/)
 env.current=make('4',['CHECK'],{status:'VERIFY',reason:'退款记录待核实',refundText:'退款资料待核实'})
 env.current.signatureChecks=[{parcelId:'P',status:'PENDING'}]; await ui.open(env.current)
 assert.match(ui.nextStep(ui.item.value),/原退款号/); assert.equal(env.calls.length,0)
}
console.log('staff decision component checks passed')
