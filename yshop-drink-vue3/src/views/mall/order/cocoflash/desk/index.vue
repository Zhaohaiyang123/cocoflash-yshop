<template>
  <ContentWrap>
    <h2>订单查询</h2><p>按完整号码查找原订单。来源暂不可查时，请稍后按原号补查。</p>
    <el-alert v-if="error" :title="error" type="error" :closable="false"><el-button v-if="orderStatus === 'error'" link @click="listMode ? list() : search()">重试</el-button></el-alert><p v-if="orderStatus === 'denied'">当前账号没有订单查询权限，请联系管理员。</p>
    <el-form v-if="canQuery" inline><el-form-item label="号码类型"><el-select v-model="kind" style="width:180px"><el-option label="商城单号" value="MALL"/><el-option label="吉客云销售单号" value="SUPPLIER"/><el-option label="微信支付交易号" value="TRANSACTION"/><el-option label="快递运单号" value="TRACKING"/></el-select></el-form-item><el-form-item><el-input v-model="query" placeholder="输入完整号码" @keyup.enter="search"/></el-form-item><el-button type="primary" :loading="loading" @click="search">查询</el-button><el-button @click="list">查看订单列表</el-button></el-form>
    <p v-if="orderStatus === 'loading'">正在读取订单…</p><p v-else-if="orderStatus === 'idle'">查询条件已变化，请重新查询。</p><el-table v-if="orderStatus === 'ready'" :data="rows" empty-text="没有找到订单"><el-table-column prop="orderNo" label="商城单号" min-width="190"/><el-table-column label="身份"><template #default="{row}">{{ role(row.role) }}</template></el-table-column><el-table-column label="原单金额"><template #default="{row}">{{ money(row.totalFen) }}</template></el-table-column><el-table-column label="订单状态"><template #default="{row}">{{ orderStateWithShipment(row.state, row.shipment, stateLabel) }}<span v-if="row.originalRead === 'INCOMPLETE_LINES'"> · 原单明细待核实</span></template></el-table-column><el-table-column label="发货"><template #default="{row}">{{ shipping(row.shipment) }}</template></el-table-column><el-table-column><template #default="{row}"><el-button link type="primary" @click="open(row)">查看原单</el-button></template></el-table-column></el-table>
    <el-pagination v-if="listMode && orderStatus === 'ready'" v-model:current-page="page" :page-size="20" :total="total" layout="prev, pager, next, total" @current-change="list"/>
  </ContentWrap>
  <ContentWrap v-if="canQuery"><h2>按批号追溯</h2><p>使用完整批号，不需要先填写订单号。</p><el-input v-model="lot" placeholder="输入完整批号" style="width:240px"/><el-button :loading="lotLoading" @click="trace(false)">查批号</el-button><el-alert v-if="lotError" :title="lotError" type="error" :closable="false"><el-button link @click="trace(false)">重试</el-button></el-alert><p v-if="lotResult && !lotResult.orders.length">没有找到匹配的实际包裹</p><div v-for="o in lotResult?.orders || []" :key="o.orderNo"><p>会员 {{ o.memberId }} · 原单 {{ o.orderNo }} <el-button link @click="openByNo(o.orderNo)">查看原单</el-button></p><p v-if="o.incompleteReason">待补查：{{ safeReason(o.incompleteReason) }}</p><p v-for="p in o.packages" :key="p.parcelId">{{ p.carrier }} · 运单 {{ p.trackingNo }} · {{ p.lines.map((x:any)=>`${x.boxes}盒 / ${x.lot || '待核实'}`).join('、') }}</p></div><el-button v-if="lotResult?.nextCursor" @click="trace(true)">下一页</el-button></ContentWrap>
  <ContentWrap><h2>待处理交仓差异</h2><p v-if="issueStatus === 'loading'">正在读取差异…</p><p v-else-if="issueStatus === 'denied'">当前账号没有查看差异的权限，请联系管理员。</p><el-alert v-else-if="issueStatus === 'error'" title="差异暂时无法读取，请重试。" type="error" :closable="false"><el-button link @click="loadIssues">重试</el-button></el-alert><template v-else-if="issueStatus === 'ready'"><el-table :data="issues" empty-text="暂无交仓差异"><el-table-column prop="orderNo" label="原单号" min-width="180"/><el-table-column label="状态"><template #default="{row}">{{ row.state === 'OPEN' ? '待处理' : row.state === 'RESOLVED' ? '已处理' : '待核实' }}</template></el-table-column><el-table-column label="原因"><template #default="{row}">{{ safeReason(row.reason) }}</template></el-table-column><el-table-column label="下一步"><template #default="{row}">{{ safeReason(row.nextAction) }}</template></el-table-column><el-table-column prop="ownerId" label="处理人"/><el-table-column><template #default="{row}"><el-button link @click="openIssue(row)">查看</el-button></template></el-table-column></el-table><el-button :disabled="issuePage<=1" @click="issuePage--;loadIssues()">上一页</el-button><el-button :disabled="issues.length<20" @click="issuePage++;loadIssues()">下一页</el-button></template></ContentWrap>
  <el-drawer v-model="visible" title="订单与来源记录" size="720px"><template v-if="item"><el-alert v-if="item.originalRead === 'INCOMPLETE_LINES'" title="原订单明细不完整，请核实原单；下方仅显示已保存的记录。" type="warning" :closable="false"/><el-descriptions :column="1" border><el-descriptions-item label="商城单号">{{ item.orderNo }}</el-descriptions-item><el-descriptions-item label="订单状态">{{ orderStateWithShipment(item.state, item.shipment, stateLabel) }}</el-descriptions-item><el-descriptions-item label="原单金额">{{ money(item.totalFen) }}</el-descriptions-item><el-descriptions-item label="供货方销售单">{{ item.supplierRead==='UNKNOWN'?'暂不可查':item.supplier?.supplierSaleId || (item.supplierIdStatus==='NOT_FOUND'?'未找到':'来源未提供') }}</el-descriptions-item><el-descriptions-item label="供货方原单状态">{{ item.supplierRead==='UNKNOWN' ? '暂不可查' : item.supplier ? `${shipmentEvidence(item.shipment).boxes && ['SUBMITTED','WAREHOUSE_CONFIRMED'].includes(item.supplier.state) ? '已交仓 · 已有发货记录' : supplierState(item.supplier.state)} · ${money(item.supplier.amountFen)}` : '未找到原销售单' }}</el-descriptions-item><el-descriptions-item label="商户收款">{{ item.merchantRead==='UNKNOWN'?'暂不可查':item.merchant ? `${merchantState(item.merchant.state)} · ${item.merchant.transactionId || '交易号待核实'} · ${money(item.merchant.amountFen)} · ${date(item.merchant.paidAt)}` : '未找到收款记录' }}</el-descriptions-item><el-descriptions-item label="退款">{{ item.refundRead==='UNKNOWN'?'暂不可查':item.refunds?.length ? item.refunds.map((r:any)=>`${r.simulated ? '模拟退款 · ' : ''}${r.refundNo} · ${money(r.amountFen)} · ${refundState(r.state)}`).join('；') + (item.refundRead==='PARTIAL' ? '；部分退款记录待核实' : '') : (item.refundRead==='PARTIAL' ? '退款记录待核实' : '未找到退款记录') }}</el-descriptions-item><el-descriptions-item label="仓库交接">{{ item.warehouseJob ? `仓库已接收 · ${item.warehouseJob}` : (shipmentEvidence(item.shipment).boxes ? '已有发货记录' : '交仓记录待核实') }}</el-descriptions-item><el-descriptions-item label="发货进度">{{ shipping(item.shipment) }}</el-descriptions-item></el-descriptions><h3>原单明细</h3><p v-for="l in item.lines" :key="l.lineId">{{ l.displayName }} · {{ l.boxes }} 盒 · {{ money(l.unitFen) }}/盒</p><h3>实际包裹</h3><el-button v-if="canQuery" :loading="shipmentRefreshStatus === 'loading'" :disabled="saving" @click="refreshShipment">刷新本单包裹</el-button><p v-if="shipmentRefreshStatus === 'error'">{{ item.shipment ? '本次读取失败，以下为之前的信息；请重试。' : '本次读取失败，请重试。' }} <span v-if="shipmentRefreshMessage">{{ shipmentRefreshMessage }}</span></p><p v-else-if="item.shipment?.incompleteReason && shipmentEvidence(item.shipment).boxes">最近一次读取不完整，以下为之前已确认的信息；请重新读取。</p><p v-else-if="item.shipment?.incompleteReason">本次物流信息不完整，请重新读取。</p><p v-if="shipmentEvidence(item.shipment).missingLot">部分已发包裹未提供批号，批号待补充。</p><p v-if="!item.shipment?.packages?.length">{{ !item.shipment || item.shipment.incompleteReason ? '包裹信息待核实' : '暂无已确认包裹' }}</p><p v-if="item.shipment?.packages?.length && !shipmentEvidence(item.shipment).consistent">包裹数量或发货信息待核实。</p><div v-for="(p, parcelIndex) in item.shipment?.packages || []" :key="`${p.parcelId}-${parcelIndex}`"><p>{{ shipmentEvidence(item.shipment).confirmed.includes(p) ? '已确认' : '待核实' }} · {{ p.carrier || '承运方待核实' }} · {{ p.trackingNo || '运单号待核实' }} · 发出 {{ date(p.dispatchedAt) }} · 揽收 {{ date(p.pickedUpAt) }} · 签收 {{ date(p.signedAt) }}</p><p v-for="l in p.lines" :key="l.lineId+l.lot">{{ l.erpSkuId }} · {{ l.boxes }} 盒 · 批号 {{ l.lot || '待核实' }}</p></div><h3>下单时镜片提醒确认</h3><template v-if="item.retailLensConsent"><p>{{ item.retailLensConsent.text }}</p><p>版本 {{ item.retailLensConsent.version }} · 确认时间 {{ date(item.retailLensConsent.acceptedAt) }} · 报价 {{ item.retailLensConsent.quoteId }}</p></template><p v-else>此订单没有确认记录</p><h3>办理记录</h3><p v-if="auditLoading">正在读取办理记录…</p><p v-else-if="!audit.length && !detailError">暂无记录</p><p v-for="(a,i) in audit" :key="i">{{ date(a.createdAt) }} · 员工 {{ a.actorId }} · {{ auditAction(a.action) }} · {{ safeReason(a.reason) }} · {{ stateLabel(a.beforeState) }} → {{ stateLabel(a.afterState) }}</p><div v-hasPermi="['cocoflash:ledger:recover']"><h3>按原单补查</h3><el-input v-model="reason" type="textarea" placeholder="填写处理原因（必填）"/><p><el-button :loading="saving" :disabled="item.originalRead === 'INCOMPLETE_LINES' || shipmentRefreshStatus === 'loading'" @click="retry">重新核实原单</el-button><el-button v-if="selectedIssue?.state === 'OPEN'" :loading="saving" :disabled="shipmentRefreshStatus === 'loading'" @click="assign">由我处理此差异</el-button></p></div><el-alert v-if="detailError" :title="detailError" type="info" :closable="false"/></template></el-drawer>
</template>
<script setup lang="ts">
import request from './staffDeskRequest'
import { createRequestScope } from './scope.mjs'
import { CACHE_KEY, useCache } from '@/hooks/web/useCache'
import { shipmentEvidence, orderStateWithShipment, createShipmentRefresh, keepShipmentEvidence } from './shipment.mjs'
import { supplierState, stateLabel, merchantState, refundState, safeReason, shipping, denied } from './display.mjs'
const permissions = useCache().wsCache.get(CACHE_KEY.USER)?.permissions || []
const canQuery = permissions.includes('*:*:*') || permissions.includes('order:store-order:query')
const orderStatus = ref(canQuery ? 'loading' : 'denied'), issueStatus = ref(canQuery ? 'loading' : 'denied')
const shipmentRefreshStatus = ref('idle'), shipmentRefreshMessage = ref(''), auditLoading = ref(false)
const viewScope = createRequestScope(), orderScope = createRequestScope(), issueScope = createRequestScope(), traceScope = createRequestScope()
const auditAction = (v:string) => ({RETRY:'重新核实', ASSIGN:'认领差异'}[v] || '办理记录')
const root='/order/cocoflash/desk'; const kind=ref('MALL'),query=ref(''),rows=ref<any[]>([]),page=ref(1),total=ref(0),listMode=ref(true),loading=ref(false),error=ref(''),visible=ref(false),item=ref<any>(null),audit=ref<any[]>([]),reason=ref(''),detailError=ref(''),saving=ref(false),lot=ref(''),lotResult=ref<any>(null),lotError=ref(''),lotLoading=ref(false),issues=ref<any[]>([]),issuePage=ref(1),selectedIssue=ref<any>(null)
const msg=(e?: any)=> e?.displayMessage || '资料暂不可查，请稍后重试'; const money=(v:any)=>v==null?'待核实':`¥${Math.floor(v/100)}.${String(v%100).padStart(2,'0')}`; const date=(v:any)=>v==null?'待核实':new Date(v).toLocaleString(); const role=(v:string)=>({STORE:'眼镜店',WHOLESALE:'批发商',RETAIL:'消费者'}[v]||'待核实');
async function list(){
  if(!canQuery)return
  if(!visible.value){viewScope.invalidate();clearView()}
  const ticket=orderScope.begin(), requestedPage=page.value
  loading.value=true;orderStatus.value='loading';error.value='';listMode.value=true;rows.value=[];total.value=0
  try{const r:any=await request.get({url:root+'/orders',params:{page:requestedPage,pageSize:20}});if(!orderScope.owns(ticket))return;rows.value=r.items;total.value=r.total;orderStatus.value='ready'}
  catch(e){if(!orderScope.owns(ticket))return;orderStatus.value=denied(e)?'denied':'error';if(orderStatus.value==='error')error.value='订单暂时无法读取，请重试。'}
  finally{if(orderScope.owns(ticket))loading.value=false}
}
async function search(){
  if(!canQuery)return
  if(!visible.value){viewScope.invalidate();clearView()}
  const ticket=orderScope.begin(), requestedKind=kind.value, requestedQuery=query.value.trim()
  if(!requestedQuery){loading.value=false;if(orderStatus.value==='loading')orderStatus.value='idle';error.value='请输入完整号码';return}
  loading.value=true;orderStatus.value='loading';error.value='';listMode.value=false;rows.value=[]
  try{const r:any=await request.get({url:root+'/search',params:{kind:requestedKind,value:requestedQuery}});if(!orderScope.owns(ticket))return;rows.value=r;orderStatus.value='ready'}
  catch(e){if(!orderScope.owns(ticket))return;orderStatus.value=denied(e)?'denied':'error';if(orderStatus.value==='error')error.value='订单暂时无法读取，请重试。'}
  finally{if(orderScope.owns(ticket))loading.value=false}
}
watch([kind,query],()=>{if(loading.value && !listMode.value){orderScope.invalidate();loading.value=false;orderStatus.value='idle';rows.value=[];error.value=''}},{flush:'sync'})
const shipmentRefresh = createShipmentRefresh({ current: () => visible.value ? item.value?.orderNo || null : null, fetchResult: (orderNo) => request.get({url:'/order/cocoflash/shipment',params:{orderNo}}), apply: (result) => { item.value = { ...item.value, shipment: keepShipmentEvidence(item.value?.shipment, result) } }, status: (value, message) => { shipmentRefreshStatus.value=value; shipmentRefreshMessage.value=message || '' } })
async function refreshShipment(){ if (canQuery && !saving.value && item.value?.orderNo) await shipmentRefresh.refresh(item.value.orderNo) }
function clearView(){shipmentRefresh.invalidate();shipmentRefreshStatus.value='idle';shipmentRefreshMessage.value='';item.value=null;audit.value=[];auditLoading.value=false;selectedIssue.value=null;reason.value='';detailError.value='';saving.value=false}
function beginView(){visible.value=false;viewScope.invalidate();clearView();return viewScope.begin()}
watch(visible,(v)=>{if(!v){viewScope.invalidate();clearView()}},{flush:'sync'})
async function readAudit(ticket:number,no:string){
  if(!viewScope.owns(ticket))return
  audit.value=[];auditLoading.value=true
  try{const result:any=await request.get({url:root+'/audit',params:{orderNo:no,page:1,pageSize:50}});if(viewScope.owns(ticket)){audit.value=result;return true}}
  catch(e){if(viewScope.owns(ticket)){audit.value=[];detailError.value=msg(e)}return false}
  finally{if(viewScope.owns(ticket))auditLoading.value=false}
}
async function showOrder(row:any,ticket:number,issue:any=null){
  if(!viewScope.owns(ticket))return
  item.value=row;selectedIssue.value=issue;visible.value=true;await readAudit(ticket,row.orderNo)
}
async function open(row:any){const ticket=beginView();await showOrder(row,ticket)}
async function openByNo(no:string,issue:any=null){
  const ticket=beginView();error.value=''
  try{const result:any=await request.get({url:root+'/search',params:{kind:'MALL',value:no}});if(!viewScope.owns(ticket))return;if(result.length && result[0].orderNo===no)await showOrder(result[0],ticket,issue);else error.value='原单不存在'}
  catch(e){if(viewScope.owns(ticket))error.value=msg(e)}
}
async function openIssue(row:any){const issue={...row};await openByNo(issue.orderNo,issue)}
async function trace(next:boolean){
  const ticket=traceScope.begin(), requestedLot=lot.value.trim(), cursor=next?lotResult.value?.nextCursor:undefined
  if(!requestedLot){lotLoading.value=false;lotError.value='请输入完整批号';return}
  lotLoading.value=true;lotError.value='';if(!next)lotResult.value=null
  try{const result:any=await request.get({url:'/order/cocoflash/shipment/trace',params:{lot:requestedLot,pageSize:20,...(next?{cursor}:{})}});if(traceScope.owns(ticket))lotResult.value=result}
  catch(e){if(traceScope.owns(ticket)){lotResult.value=null;lotError.value=msg(e)}}
  finally{if(traceScope.owns(ticket))lotLoading.value=false}
}
watch(lot,()=>{traceScope.invalidate();lotLoading.value=false;lotResult.value=null;lotError.value=''},{flush:'sync'})
async function retry(){
  if(saving.value || shipmentRefreshStatus.value==='loading' || !item.value)return
  const no=item.value.orderNo, why=reason.value.trim()
  if(!why){detailError.value='请填写处理原因';return}
  const ticket=viewScope.begin()
  shipmentRefresh.invalidate();shipmentRefreshStatus.value='idle';shipmentRefreshMessage.value='';audit.value=[];auditLoading.value=false;saving.value=true;detailError.value=''
  try{
    const result:any=await request.post({url:root+'/retry',data:{orderNo:no,reason:why}})
    if(!viewScope.owns(ticket))return
    const rows:any=await request.get({url:root+'/search',params:{kind:'MALL',value:no}})
    if(!viewScope.owns(ticket))return
    if(!rows.length || rows[0].orderNo!==no){detailError.value='原单暂不可查，请重新读取';return}
    const previousShipment=item.value?.shipment, nextShipment=rows[0].shipment
    item.value={...rows[0],shipment:nextShipment ? keepShipmentEvidence(previousShipment,nextShipment) : previousShipment ? {...previousShipment,incompleteReason:'原单回读暂未提供包裹信息'} : null}
    detailError.value=`来源结果：${stateLabel(result.state)} · ${safeReason(result.reason)}`
    await readAudit(ticket,no)
    if(viewScope.owns(ticket))await loadIssues()
  }catch(e){if(viewScope.owns(ticket))detailError.value=msg(e)}
  finally{if(viewScope.owns(ticket))saving.value=false}
}
async function assign(){
  if(saving.value || shipmentRefreshStatus.value==='loading' || !item.value || !selectedIssue.value)return
  const no=item.value.orderNo, issue={...selectedIssue.value}, why=reason.value.trim()
  if(!why){detailError.value='请填写处理原因';return}
  if(issue.orderNo!==no){detailError.value='当前差异与原单不一致，请重新读取';return}
  const ticket=viewScope.begin()
  shipmentRefresh.invalidate();shipmentRefreshStatus.value='idle';shipmentRefreshMessage.value='';audit.value=[];auditLoading.value=false;saving.value=true;detailError.value=''
  try{
    await request.post({url:root+'/exceptions/assign',data:{orderNo:no,kind:issue.kind,issueKey:issue.issueKey,reason:why}})
    if(!viewScope.owns(ticket))return
    const auditRead=await readAudit(ticket,no)
    if(!viewScope.owns(ticket))return
    detailError.value=auditRead?'已记录处理人':'已记录处理人，办理记录暂不可查，请重新读取';await loadIssues()
  }catch(e){if(viewScope.owns(ticket))detailError.value=msg(e)}
  finally{if(viewScope.owns(ticket))saving.value=false}
}
async function loadIssues(){
  if(!canQuery)return
  const ticket=issueScope.begin(), requestedPage=issuePage.value
  issueStatus.value='loading';issues.value=[]
  try{const result:any=await request.get({url:root+'/operations/exceptions',params:{page:requestedPage,pageSize:20}});if(issueScope.owns(ticket)){issues.value=result;issueStatus.value='ready'}}
  catch(e){if(issueScope.owns(ticket))issueStatus.value=denied(e)?'denied':'error'}
}

onBeforeUnmount(()=>{viewScope.invalidate();orderScope.invalidate();issueScope.invalidate();traceScope.invalidate();shipmentRefresh.invalidate()})
onMounted(()=>{if(canQuery){list();loadIssues()}})
</script>
