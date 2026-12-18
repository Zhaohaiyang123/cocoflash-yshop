import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import * as center from '../yshop-drink-uniapp-vue3/components/cocoflash/order-center.mjs'

const folder = new URL('../yshop-drink-uniapp-vue3/components/cocoflash/', import.meta.url)
const keys = ['ALL','PAY','SHIP','RECEIVE','REVIEW','AFTER_SALE','CLOSED']
const counts = { ALL:21, PAY:5, SHIP:5, RECEIVE:5, REVIEW:4, AFTER_SALE:3, CLOSED:2 }
const row = id => ({
  order:{ orderCreated:true, orderNo:String(id), state:'WAIT_PAY', snapshot:{ totalFen:500 },
    lines:[{ lineId:'s-1', displayName:'Synthetic', unitFen:250, boxes:2 }] },
  statusText:'待付款', category:'PAY', createdAt:1797372000000
})
const page = (total, size, offset = 0) => ({
  total, counts, list:Array.from({length:Math.max(0, Math.min(total-offset,size))}, (_,i)=>row(i+offset+1))
})
console.log('RAW', JSON.stringify(row(1)))
function component(name, extra, names, plant) {
  let script = readFileSync(new URL(name+'.vue', folder), 'utf8')
    .match(/<script setup>([\s\S]+?)<\/script>/)[1].replace(/^import .+$/gm,'')
  if (plant) {
    assert.ok(script.includes(plant[0]), 'mutation target missing')
    script = script.replace(...plant)
  }
  const deps = {
    ...center, ref:value=>({value}), onMounted(){}, onUnmounted(){}, defineExpose(){}, defineEmits:()=>()=>{},
    token:()=> 'synthetic', cartScope:()=> 'member', ...extra
  }
  return new Function(...Object.keys(deps),script+'\nreturn {'+names+'}')(...Object.values(deps))
}
const list = (extra, plant) => component('OrderList',extra,
  'load,select,search,page,query,orders,error,turn,open,filter,reset,loading',plant)
async function navigation(plant) {
  const calls = [], paths = []
  let scope = 'member'
  const uni = { switchTab:o=>paths.push(o.url), navigateTo:o=>paths.push(o.url), pageScrollTo(){} }
  const deps = { uni, cartScope:()=>scope, call:async path=>{
    calls.push(path)
    const params = new URL(path,'https://example.invalid').searchParams
    const size = Number(params.get('pageSize'))
    return page(counts[params.get('filter')],size,(Number(params.get('page'))-1)*size)
  }}
  const my = component('MyOrders',deps,'load,entries,counts,jump,shortcuts,open')
  await my.load()
  assert.equal(calls[0],'/order/cocoflash/center?page=1&pageSize=2&filter=ALL&q=')
  assert.deepEqual(my.shortcuts.map(item=>item.key),keys.slice(1,6))
  assert.deepEqual(my.counts.value,counts)
  assert.equal(my.entries.value.length,2)
  const ui = list(deps,plant)
  for (const key of keys) {
    if (key !== 'CLOSED') {
      my.jump(key)
      assert.equal(paths.at(-1),'/pages/order/order')
      await ui.load()
    } else await ui.select(key)
    assert.equal(calls.at(-1),'/order/cocoflash/center?page=1&pageSize=20&filter='+key+'&q=')
    assert.equal(ui.filter.value,key)
  }
  await ui.reset()
  await ui.turn(1)
  assert.equal(ui.orders.value.length,1)
  ui.open(ui.orders.value[0])
  assert.equal(paths.at(-1),'/pages-cocoflash/order-detail?orderNo=21')
  await ui.load()
  assert.equal(ui.page.value,2)
  await ui.turn(-1)
  ui.search({detail:{value:' 框 & +# '}})
  assert.equal(ui.orders.value.length,0)
  await ui.select('SHIP')
  assert.equal(calls.at(-1),'/order/cocoflash/center?page=1&pageSize=20&filter=SHIP&q='+encodeURIComponent('框 & +#'))
  await ui.load()
  assert.equal(ui.filter.value,'SHIP')
  assert.equal(ui.query.value,' 框 & +# ')
  const before = paths.length
  scope = 'different'
  my.open(my.entries.value[0])
  await ui.open(ui.orders.value[0])
  assert.equal(paths.length,before)
  assert.equal(my.entries.value.length,0)
  assert.equal(ui.query.value,'')
  assert.equal(ui.filter.value,'ALL')
}
async function late(plant) {
  let resolveFirst
  const ui = list({ call:p=>p.includes('filter=PAY') ? new Promise(r=>{resolveFirst=r}) : page(1,20) },plant)
  await ui.load()
  const old = ui.select('PAY')
  await ui.select('CLOSED')
  resolveFirst(page(4,20))
  await old
  assert.equal(ui.orders.value.length,1,'old filter overwrote current result')
}
async function myRace(plant) {
  let access = 'old', finish
  const my = component('MyOrders',{
    token:()=>access, call:()=> access === 'old' ? new Promise(r=>{finish=r}) : page(1,2)
  }, 'load,entries',plant)
  const prior = my.load()
  access = 'new'
  await my.load()
  finish(page(2,2))
  await prior
  assert.equal(my.entries.value.length,1,'old recent rows returned')
}
await navigation()
await late()
await myRace()
const sample = page(1,20)
assert.throws(()=>center.readCenter({...sample,list:[row('bad')]},1,20),/返回不完整/)
assert.throws(()=>center.readCenter({...sample,list:[row(1),row(1)],total:2},1,20),/返回不完整/)
assert.throws(()=>center.readCenter({...sample,counts:null},1,20),/返回不完整/)
const paidAt = 1797372010000
const paid = {...row(1),order:{...row(1).order,state:'PAID',paidAt},category:'SHIP',payment:{amountFen:500,paidAt,channel:'LOCAL_SIMULATOR',transactionId:'fixture-01'}}
assert.equal(center.cardInfo(paid).label,'模拟实付')
assert.equal(center.cardInfo({...paid,category:'CHECK'}).label,'合计')
const negatives = [
  ...[null, undefined, '  ', ' - ', 'None', ' undefined ', 'NULL', '0'].map(transactionId=>({payment:{...paid.payment,transactionId}})),
  {order:{...paid.order,canPay:true}},
  {order:{...paid.order,state:'WAIT_PAY'}},
  {payment:{...paid.payment,amountFen:501}},
  {payment:{...paid.payment,paidAt:paidAt+1}},
  {payment:{...paid.payment,channel:'OTHER'}},
  {order:{...paid.order,snapshot:{totalFen:0}},payment:{...paid.payment,amountFen:0}}
]
for (const patch of negatives) {
  const info = center.cardInfo({...paid,...patch})
  assert.equal(info.label,'合计',JSON.stringify(patch))
  assert.equal(info.canPay,false)
}
console.log('PASS: rejected inconsistent simulated receipts',negatives.length)
console.log('PASS: seven filter requests, My counts, last page, encoded search, original route, account reset, malformed center and amount labels')
for (const [check, mutation] of [
  [navigation,['filter.value = key',"filter.value = 'ALL'"]],
  [navigation,['if (!current() || !signed.value)', 'if (!signed.value)']],
  [late,['if (attempt !== generation) return','']],
  [myRace,['if (attempt !== generation || !current()) return','']]
]) {
  await assert.rejects(()=>check(mutation), { name:'AssertionError' })
  console.log('CAUGHT',mutation[0])
}
