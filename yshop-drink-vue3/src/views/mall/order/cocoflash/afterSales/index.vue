<template>
  <ContentWrap>
    <div class="heading"
      ><div><h2>售后管理</h2><p>核对顾客申请、处理退货和退款。审核与退款分别记录。</p></div></div
    >
    <p v-if="!canQuery">当前账号没有售后查询权限，请联系管理员。</p>
    <template v-else>
      <el-form inline @submit.prevent="search"
        ><el-form-item label="进度"
          ><el-select v-model="filter" style="width: 170px"
            ><el-option label="全部进度" value="" /><el-option
              v-for="(label, key) in filterStates"
              :key="key"
              :label="label"
              :value="key" /></el-select></el-form-item
        ><el-form-item
          ><el-input
            v-model="keyword"
            placeholder="完整商城单号或售后号"
            clearable
            @keyup.enter="search" /></el-form-item
        ><el-button type="primary" @click="search">查询</el-button
        ><el-button @click="reset">重置</el-button></el-form
      >
      <el-alert v-if="listError" :title="listError" type="error" :closable="false"
        ><el-button link @click="load">重试</el-button></el-alert
      >
      <el-table v-loading="loading" :data="rows" empty-text="没有找到售后申请"
        ><el-table-column label="售后号 / 商城单号" min-width="190"
          ><template #default="{ row }"
            >{{ row.afterSaleNo }}<br /><small>{{ row.orderNo }}</small></template
          ></el-table-column
        ><el-table-column label="申请类型 / 原因" min-width="150"
          ><template #default="{ row }"
            >{{ remedy(row.remedy) }}<br /><small>{{
              reasonLabel(row.reasonCode)
            }}</small></template
          ></el-table-column
        ><el-table-column label="申请金额"
          ><template #default="{ row }">{{ money(row.reservedFen) }}</template></el-table-column
        ><el-table-column label="进度" min-width="130"
          ><template #default="{ row }"
            ><el-tag>{{ queueState(row) }}</el-tag></template
          ></el-table-column
        ><el-table-column label="申请时间" min-width="150"
          ><template #default="{ row }">{{ date(row.createdAt) }}</template></el-table-column
        ><el-table-column label="操作" width="100"
          ><template #default="{ row }"
            ><el-button link type="primary" @click="open(row)">查看详情</el-button></template
          ></el-table-column
        ></el-table
      >
      <el-pagination
        v-model:current-page="page"
        :page-size="20"
        :total="total"
        layout="prev, pager, next, total"
        @current-change="load"
      />
    </template>
  </ContentWrap>
  <el-drawer v-model="visible" title="售后详情" size="min(720px, 95%)" @closed="close">
    <p v-if="detailLoading">正在读取详情…</p
    ><el-alert v-if="detailError" :title="detailError" type="warning" :closable="false"
      ><el-button v-if="selected && !saving && !item" link @click="refresh()"
        >核对进度</el-button
      ></el-alert
    >
    <p v-if="!item && selected && heldReference(selected)">
      原退款号：{{ heldReference(selected) }} · 结果待核实，请继续核对。
    </p>
    <template v-if="item">
      <div class="heading"
        ><h3>{{ item.afterSaleNo }}</h3
        ><el-tag>{{ detailState(item) }}</el-tag></div
      >
      <el-alert
        v-if="item.simulated === true"
        title="本机模拟付款：此处不会退真钱。"
        type="warning"
        :closable="false"
      />
      <el-descriptions :column="2" border
        ><el-descriptions-item label="商城单号">{{ item.orderNo }}</el-descriptions-item
        ><el-descriptions-item label="原单实付">{{
          money(item.orderTotalFen)
        }}</el-descriptions-item
        ><el-descriptions-item label="顾客身份">{{ role(item.role) }}</el-descriptions-item
        ><el-descriptions-item label="申请类型">{{ remedy(item.remedy) }}</el-descriptions-item
        ><el-descriptions-item label="审核决定">{{
          remedy(item.approvedRemedy)
        }}</el-descriptions-item
        ><el-descriptions-item label="申请原因">{{
          reasonLabel(item.reasonCode)
        }}</el-descriptions-item
        ><el-descriptions-item label="顾客说明">{{ detailValue(item, item.details) }}</el-descriptions-item
        ><el-descriptions-item label="申请上限">{{ money(item.reservedFen) }}</el-descriptions-item
        ><el-descriptions-item label="核准金额">{{ money(item.decision?.amountFen) }}</el-descriptions-item
        ><el-descriptions-item label="收货差异说明">{{
          detailValue(item, item.receiptReason)
        }}</el-descriptions-item
        ><el-descriptions-item label="退件验收">{{
          receiptDisplay(item)
        }}</el-descriptions-item
        ><el-descriptions-item label="寄回运单">{{
          detailValue(item, item.trackingNo)
        }}</el-descriptions-item
        ><el-descriptions-item label="寄回说明">{{
          detailValue(item, item.returnAddress)
        }}</el-descriptions-item
        ><el-descriptions-item label="处理说明">{{
          detailValue(item, item.decisionReason)
        }}</el-descriptions-item
        ><el-descriptions-item label="退款编号">{{
          heldReference(item) || (heldDetail(item) ? '待核实' : '尚未提供')
        }}</el-descriptions-item
        ><el-descriptions-item label="退款结果">{{ refundLabel(item) }}</el-descriptions-item
        ><el-descriptions-item label="审核人 / 时间"
          >{{ detailValue(item, item.reviewActor) }} / {{ heldDetail(item) ? '待核实' : date(item.reviewedAt) }}</el-descriptions-item
        ><el-descriptions-item label="退款人 / 时间"
          >{{ detailValue(item, item.refundActor) }} /
          {{ heldDetail(item) ? '待核实' : date(item.refundRequestedAt) }}</el-descriptions-item
        ></el-descriptions
      >
      <h3>申请明细</h3
      ><p v-for="(line, i) in item.lines" :key="i"
        >{{ line.displayName || '商品待核实' }} · {{ showValues(line.values) }} · 明细
        {{ line.lineId }} · 包裹 {{ detailValue(item, line.parcelId) }} · {{ line.boxes }} 盒 ×
        {{ money(line.unitFen) }}</p
      >
      <template v-if="displayReceipts.length">
        <h3>当前仓库退件明细</h3>
        <p v-for="(line, i) in displayReceipts" :key="i">
          明细 {{ line.lineId }} · 包裹 {{ line.parcelId || '未关联' }} · 批号
          {{ detailValue(item, line.lot) }} · {{ line.boxes }} 盒 · {{ receiptResult(line.result) }}
        </p>
      </template>
      <el-alert v-if="nextStep(item)" :title="nextStep(item)" type="info" :closable="false" />
      <div v-if="Array.isArray(item.signatureChecks) && item.signatureChecks.length" class="action">
        <h3>包裹签收核实</h3>
        <p v-for="check in item.signatureChecks" :key="check.parcelId">包裹 {{ check.trackingNo || check.parcelId }} · 申请 {{ check.submittedDate }} · 原期限 {{ check.returnDays }} 天 · 签收 {{ check.signedDate || '待核实' }} · 截止 {{ check.deadline || '待核实' }} · {{ ({ PENDING: '待核实', IN_TIME: '期限内', EXPIRED: '已超过期限' } as any)[check.status] || '待核实' }} · 凭证 {{ ({ DELIVERY_RECORD: '物流记录', RECIPIENT_CONFIRMATION: '收件人确认', OTHER: '其他' } as any)[check.proofType] || '未提供' }} · {{ check.reason || '暂无说明' }}</p>
        <template v-if="canReview && allowed('VERIFY_SIGNATURE')">
          <el-select v-model="signatureParcel" placeholder="选择待核实包裹"><el-option v-for="check in item.signatureChecks.filter((x: any) => x.status === 'PENDING')" :key="check.parcelId" :label="check.trackingNo || check.parcelId" :value="check.parcelId" /></el-select>
          <el-date-picker v-model="signatureDate" type="date" value-format="YYYY-MM-DD" placeholder="签收日期" />
          <el-select v-model="signatureProof" placeholder="凭证类型"><el-option label="物流记录" value="DELIVERY_RECORD" /><el-option label="收件人确认" value="RECIPIENT_CONFIRMATION" /><el-option label="其他" value="OTHER" /></el-select>
          <el-input v-model="signatureReason" type="textarea" placeholder="填写核实依据（必填）" />
          <el-button :disabled="saving" @click="verifySignature">提交签收核实</el-button>
        </template>
      </div>
      <div
        v-if="canReview && (allowed('REVIEW_DECLINE') || allowed('REVIEW_RETURN') || allowed('REVIEW_REFUND'))"
        class="action"
        ><h3>处理申请</h3><p>审核只记录决定，不会发起退款。</p
        ><el-input v-if="allowed('REVIEW_RETURN') || allowed('REVIEW_REFUND')" v-model="amount" placeholder="核准金额（元），例如 18.00" /><el-input
          v-model="reason"
          type="textarea"
          placeholder="填写给顾客的处理说明（必填）"
        /><el-input
          v-if="allowed('REVIEW_RETURN') || allowed('REVIEW_REFUND')"
          v-model="address"
          type="textarea"
          placeholder="退货退款请填写寄回地址及要求"
        /><div class="buttons"
          ><el-button v-if="allowed('REVIEW_DECLINE')" :disabled="saving" @click="review('DECLINED')">拒绝申请</el-button
          ><el-button v-if="allowed('REVIEW_RETURN')" :disabled="saving" @click="review('RETURN_REFUND')">同意退货退款</el-button
          ><el-button v-if="allowed('REVIEW_REFUND')" type="primary" :disabled="saving" @click="review('REFUND_ONLY')"
            >同意只退款</el-button
          ></div
        ></div
      >
      <div v-if="canReview && allowed('RESOLVE')" class="action">
        <h3>实收有差异时 · 核对退件</h3>
        <p>仅展示仓库已登记的明细，不能改库存。收货记录变化后需重新核对。</p>
        <p>原核准金额上限 {{ money(item.decision?.amountFen) }}。处理后仍需另行确认退款。</p>
        <el-input v-model="receiptAmount" placeholder="本次核准金额（元），不能超过原核准金额" />
        <el-input v-model="receiptReason" type="textarea" placeholder="说明核实结果（必填）" />
        <div class="buttons"
          ><el-button :disabled="saving" type="primary" @click="resolveReceipt"
            >确认差异处理</el-button
          ></div
        >
      </div>
      <el-alert v-if="blocked" title="结果待核实，请核对原售后进度。" type="warning" :closable="false" />
      <el-alert v-if="item.decision?.reason" :title="item.decision.reason" type="warning" :closable="false" />
      <div class="buttons"
        ><el-button :loading="saving" @click="refresh">核对进度</el-button
        ><el-button
          v-if="canPay && allowed('REFUND')"
          type="primary"
          :disabled="saving"
          @click="confirmRefund"
          >发起{{ item.simulated ? '模拟' : '' }}退款 {{ money(item.decision?.amountFen) }}</el-button
        ></div
      >
      <h3>处理记录</h3><p v-if="!displayEvents.length">{{ emptyHistory(item) }}</p
      ><p v-for="(event, i) in displayEvents" :key="i"
        >{{ date(event.createdAt) }} · {{ event.actorId === '0' || event.actorId === 0 ? '系统核对' : (event.actorId || '待核实') }} ·
        {{ receiptEventLabel(item, event) }}
        {{ eventAction(event.action) }} · {{ eventReason(event) }} ·
        {{ receiptEventFact(event) }}</p
      >
    </template>
  </el-drawer>
</template>
<script setup lang="ts">
import request from '../desk/staffDeskRequest'
import { CACHE_KEY, useCache } from '@/hooks/web/useCache'
import { ElMessageBox } from 'element-plus'
import { money, fen } from './format.mjs'
import { createDecisionStore } from './decision.mjs'
const permissions = useCache().wsCache.get(CACHE_KEY.USER)?.permissions || []
const has = (p: string) => permissions.includes('*:*:*') || permissions.includes(p)
const canQuery = has('cocoflash:after-sale:query'), canReview = canQuery && has('cocoflash:after-sale:review'), canPay = canQuery && has('cocoflash:after-sale:refund')
const root = '/order/cocoflash/after-sales'
const filterStates: any = { WAIT_STAFF: '待客服审核', WAIT_RETURN: '等待退货验收', READY_REFUND: '待退款', REFUND_PENDING: '退款处理中', REFUND_FAILED: '退款未成功', REFUNDED: '退款已确认', DECLINED: '申请未通过' }
const remedy = (s: string) => ({ REFUND_ONLY: '只退款', RETURN_REFUND: '退货退款', DECLINED: '已拒绝' } as any)[s] || '待核实'
const role = (s: string) => ({ RETAIL: '消费者', STORE: '眼镜店', WHOLESALE: '批发商' } as any)[s] || '待核实'
const date = (v: any) => v ? new Date(v).toLocaleString() : '未提供'
const showValues = (v: any) => Array.isArray(v) ? v.join(' · ') : typeof v === 'string' ? v : v && typeof v === 'object' ? Object.entries(v).map(([k, x]) => `${k}：${x}`).join(' · ') : '规格待核实'
const reasonLabel = (v: string) => ({ PERSONAL: '个人原因', QUALITY: '质量问题', WRONG_ITEM: '商品发错', DAMAGED: '商品破损', MISSING: '商品少发', LOST: '物流丢失', SELLER_UNABLE: '商家无法发货' } as any)[v] || '原因待核实'
const nextStep = (d: any) => {
  if (heldDetail(d)) return '记录待核实，请刷新进度后处理。'
  if (d.decision?.actions?.includes('VERIFY_SIGNATURE') && d.signatureChecks?.some((x: any) => x.status === 'PENDING')) return '缺少签收日期：先核实包裹签收凭证，保留原申请时间；不要猜测日期。'
  if (d.decision?.actions?.includes('REVIEW_DECLINE') && d.signatureChecks?.some((x: any) => x.status === 'EXPIRED')) return '已超期，仅可拒绝，不得通过或退款。请核对订单约定和首次申请时间。'
  if (d.decision?.status === 'VERIFY') {
    if (d.decision.refundText === '尚未发起退款') {
      if (d.signatureChecks?.some((x: any) => x.status === 'PENDING')) return '已受理，待核实签收。请等待有审核权限的客服核实凭证，保留首次申请时间。'
      if (d.signatureChecks?.some((x: any) => x.status === 'EXPIRED')) return '已超过原订单申请期限，请等待有审核权限的客服处理。'
      return d.decision.statusText
    }
    if (/^(原订单|历史申请原始资料)/.test(d.decision.reason)) return d.decision.reason
  }
  if (d.decision?.status === 'PROCESSING' || d.decision?.status === 'VERIFY') return '保留原退款号，核对支付结果；结果未明确前不要重复退款。'
  if (d.decision?.status === 'FAILED') return '核对微信失败结果与原退款号，复核额度后再处理。'
  if (d.state === 'WAIT_RETURN' || d.decision?.status === 'AWAIT_RETURN' || d.decision?.actions?.includes('RESOLVE')) return '核对仓库实收数量；规格或批次不符的商品不要计入。按原成交价和剩余额度核算，数量更正后重新确认。'
  if (['WRONG_ITEM', 'DAMAGED'].includes(d.reasonCode)) return '核对订单、商品标识和凭证，再确认寄回和运费安排。'
  if (['MISSING', 'LOST'].includes(d.reasonCode)) return '核对订单、拣货和发货数量，仅处理核实缺失的部分。'
  return ''
}
const receiptResult = (v: string) => ({ ACCEPTED: '验收通过', DAMAGED: '收货破损' } as any)[v] || v || '结果待核实'
const eventAction = (v: string) => ({ REVIEW: '审核申请', REVIEW_DECLINED: '拒绝申请', REVIEW_REFUND_ONLY: '同意只退款', REVIEW_RETURN_REFUND: '同意退货退款', RECEIPT_MATCHED: '核实收齐', RECEIPT_RESOLUTION: '核对退件差异', REFUND: '发起退款', REFUND_REQUEST: '发起退款' } as any)[v] || '处理记录'
const receiptEventLabel = (d: any, e: any) => ['RECEIPT_MATCHED', 'RECEIPT_RESOLUTION'].includes(e?.action) ? (e.eventId === d.decision?.receiptEventId ? '当前核实 · ' : '历史记录 · ') : ''
const eventReason = (e: any) => e.reason || '无说明'
const receiptEventFact = (e: any) => money(e.amountFen)
const detailValue = (_d: any, v: any, empty = '未提供') => v || empty
const receiptDisplay = (d: any) => ({ NOT_REQUIRED: '不涉及退货', PENDING: '等待仓库验收', VERIFIED: '已核实' } as any)[d.receiptStatus] || '退件状态待核实'
const emptyHistory = () => '暂无记录'
const store = createDecisionStore(sessionStorage)
const revision = ref(0)
const rows = ref<any[]>([]), page = ref(1), total = ref(0), filter = ref(''), keyword = ref(''), loading = ref(false), listError = ref(''), visible = ref(false), selected = ref<any>(null), item = ref<any>(null), detailLoading = ref(false), detailError = ref(''), saving = ref(false), amount = ref(''), reason = ref(''), address = ref(''), receiptAmount = ref(''), receiptReason = ref('')
const signatureParcel = ref(''), signatureDate = ref(''), signatureProof = ref(''), signatureReason = ref('')
let listSeq = 0, viewSeq = 0
const entry = (d: any) => { revision.value; return d ? store.read(d) : null }
const heldDetail = (d: any) => !entry(d) || entry(d).held
const heldReference = (d: any) => entry(d)?.reference || entry(d)?.decision?.refundNo || ''
const queueState = (d: any) => heldDetail(d) ? '待核实' : entry(d).decision.statusText
const detailState = queueState
const refundLabel = (d: any) => heldDetail(d) ? '待核实' : entry(d).decision.refundText
const blocked = computed(() => heldDetail(item.value))
const allowed = (action: string) => !!item.value && !blocked.value && item.value._detailVersion === entry(item.value)?.decision?.version && entry(item.value)?.decision?.actions.includes(action)
const displayReceipts = computed(() => [item.value?.warehouseReceiptItems, item.value?.warehouseReceipts].flatMap((v: any) => Array.isArray(v) ? v : []))
const displayEvents = computed(() => Array.isArray(item.value?.events) ? item.value.events : [])
function accept(d: any, recovery = false) {
  const previous = entry(d), before = previous?.decision?.version
  const result = store.accept(d, { recovery }); revision.value++
  if (item.value && sameCase(item.value, d) && (result?.held || (before && before !== result?.decision?.version))) ElMessageBox.close()
  return result
}
function projected(d: any) { const e = entry(d); return { ...d, _detailVersion: d._detailVersion || d.decision?.version, decision: e?.decision || null } }
function updateSelected() { if (item.value) item.value = projected(item.value) }
async function load() {
  if (!canQuery) return
  const seq = ++listSeq; loading.value = true; listError.value = ''
  try {
    const r: any = await request.get({ url: root + '/page', params: { page: page.value, pageSize: 20, state: filter.value, keyword: keyword.value.trim() } })
    if (seq !== listSeq) return
    if (!Array.isArray(r?.list) || !Number.isSafeInteger(r.total)) throw Error()
    r.list.forEach((d: any) => accept(d)); rows.value = r.list; total.value = r.total; updateSelected()
  } catch { if (seq === listSeq) { if (item.value) accept({ ...toRaw(item.value), decision: null }); listError.value = '售后列表暂时无法读取，请重试。' } }
  finally { if (seq === listSeq) loading.value = false }
}
function search() { page.value = 1; load() }
function reset() { filter.value = ''; keyword.value = ''; search() }
function close() { signatureParcel.value = ''; signatureDate.value = ''; signatureProof.value = ''; signatureReason.value = ''; viewSeq++; saving.value = false; item.value = null; selected.value = null; detailError.value = '' }
const sameCase = (a: any, b: any) => a?.orderNo === b?.orderNo && a?.afterSaleNo === b?.afterSaleNo
async function open(row: any) {
  const seq = ++viewSeq; selected.value = { orderNo: row.orderNo, afterSaleNo: row.afterSaleNo }; item.value = null; saving.value = false; visible.value = true; detailLoading.value = true; detailError.value = ''
  amount.value = ''; reason.value = ''; address.value = ''; receiptAmount.value = ''; receiptReason.value = ''; signatureParcel.value = ''; signatureDate.value = ''; signatureProof.value = ''; signatureReason.value = ''
  try {
    const d: any = await request.get({ url: root + '/detail', params: { afterSaleNo: row.afterSaleNo } })
    if (!sameCase(row, d)) { accept({ ...row, decision: null }); throw Error() }
    accept(d)
    if (seq === viewSeq) { item.value = projected(d); amount.value = money(d.reservedFen).replace('¥', ''); if (d.decision?.version !== entry(d)?.decision?.version) detailError.value = '详情已过期，请重新读取。' }
    else if (item.value && sameCase(item.value, d)) updateSelected()
  } catch { if (seq === viewSeq) detailError.value = '详情无法读取，请核对进度。' }
  finally { if (seq === viewSeq) detailLoading.value = false }
}
async function refresh() {
  const s = item.value || selected.value; if (!s || saving.value) return
  const seq = viewSeq; saving.value = true; detailError.value = ''
  try {
    const d: any = await request.post({ url: root + '/refresh', data: { orderNo: s.orderNo, afterSaleNo: s.afterSaleNo } })
    if (!sameCase(s, d)) { accept({ ...s, decision: null }); throw Error() }
    accept(d, true)
    if (seq === viewSeq) item.value = projected(d)
    else if (item.value && sameCase(item.value, d)) updateSelected()
    await load()
  } catch { if (seq === viewSeq) { accept({ ...toRaw(s), decision: null }); detailError.value = '结果待核实，请按原退款号重试。' } }
  finally { if (seq === viewSeq) saving.value = false }
}
async function readSame(s: any, seq: number) {
  const d: any = await request.get({ url: root + '/detail', params: { afterSaleNo: s.afterSaleNo } })
  if (!sameCase(s, d)) { accept({ ...s, decision: null }); throw Error() }
  const result = accept(d)
  if (item.value && sameCase(item.value, d)) updateSelected()
  if (seq !== viewSeq || !result || result.held || d.decision?.version !== s.decision.version || result.decision?.version !== s.decision.version) throw Error()
}
async function submit(action: string, endpoint: string, data: any, confirm = false) {
  if (!item.value || saving.value || !allowed(action)) return
  const s = structuredClone(toRaw(item.value)), seq = viewSeq; saving.value = true; detailError.value = ''; let posted = false
  try {
    await readSame(s, seq)
    if (confirm) {
      const receipt = s.decision.receiptEventId && Array.isArray(s.events) ? s.events.find((e: any) => e.eventId === s.decision.receiptEventId) : null
      const boxes = Number.isSafeInteger(receipt?.receiptBoxes) && receipt.receiptBoxes >= 0 ? `\n当前核实收货 ${receipt.receiptBoxes} 盒` : ''
      await ElMessageBox.confirm(`商城单号 ${s.orderNo}\n售后号 ${s.afterSaleNo}\n原退款号 ${s.decision.refundNo || '待核实'}\n核准退款 ${money(s.decision.amountFen)}${boxes}${s.simulated === true ? '\n本机模拟，不会退真钱' : ''}`, '确认原路退款', { confirmButtonText: '确认退款', cancelButtonText: '取消', type: 'warning', customClass: 'cocoflash-refund-confirm' })
      await readSame(s, seq)
    }
    if (seq !== viewSeq || !allowed(action) || entry(s)?.decision?.version !== s.decision.version) throw Error()
    accept({ ...s, decision: null }); posted = true
    const d: any = await request.post({ url: root + endpoint, data: { orderNo: s.orderNo, afterSaleNo: s.afterSaleNo, ...data, decisionVersion: s.decision.version } })
    if (!sameCase(s, d)) { accept({ ...s, decision: null }); throw Error() }
    accept(d, true)
    if (seq === viewSeq) item.value = projected(d)
    else if (item.value && sameCase(item.value, d)) updateSelected()
    await load()
  } catch (e: any) {
    if (e !== 'cancel' && e !== 'close') {
      if (posted || (seq === viewSeq && entry(s)?.decision?.version === s.decision.version)) accept({ ...s, decision: null })
      if (seq === viewSeq) { updateSelected(); detailError.value = posted ? (action === 'VERIFY_SIGNATURE' ? '签收核实结果待确认，请核对原售后进度。' : '提交结果待核实，请按原退款号核对进度。') : '申请已变化，请重新核对后操作。' }
    }
  } finally { if (seq === viewSeq) saving.value = false }
}
function verifySignature() {
  if (!canReview || !allowed('VERIFY_SIGNATURE')) return
  if (!item.value?.signatureChecks?.some((x: any) => x.parcelId === signatureParcel.value && x.status === 'PENDING') || (!/^\d{4}-\d{2}-\d{2}$/.test(signatureDate.value) || Number.isNaN(Date.parse(signatureDate.value)) || new Date(signatureDate.value).toISOString().slice(0, 10) !== signatureDate.value) || !['DELIVERY_RECORD', 'RECIPIENT_CONFIRMATION', 'OTHER'].includes(signatureProof.value) || !signatureReason.value.trim()) { detailError.value = '请选择待核实包裹、签收日期和凭证类型，并填写核实依据。'; return }
  submit('VERIFY_SIGNATURE', '/verify-signature', { parcelId: signatureParcel.value, signedDate: signatureDate.value, proofType: signatureProof.value, reason: signatureReason.value.trim() })
}
function review(value: string) {
  const action = ({ DECLINED: 'REVIEW_DECLINE', RETURN_REFUND: 'REVIEW_RETURN', REFUND_ONLY: 'REVIEW_REFUND' } as any)[value]
  const approvedFen = value === 'DECLINED' ? 0 : fen(amount.value.trim())
  if (!reason.value.trim() || approvedFen === null || (value !== 'DECLINED' && approvedFen <= 0) || (value === 'RETURN_REFUND' && !address.value.trim())) { detailError.value = '请填写处理说明、正确的核准金额；退货退款还需填写寄回说明。'; return }
  submit(action, '/review', { decision: value, reason: reason.value.trim(), approvedFen, returnAddress: address.value.trim() })
}
function resolveReceipt() {
  const approvedFen = fen(receiptAmount.value.trim()), lines = item.value?.warehouseReceiptItems
  if (!receiptReason.value.trim() || approvedFen === null || !Array.isArray(lines) || !lines.length) { detailError.value = '请核对收货明细并填写金额和说明。'; return }
  submit('RESOLVE', '/resolve', { evidenceHash: item.value.receiptHash, reason: receiptReason.value.trim(), approvedFen, lines: lines.map((x: any) => ({ lineId: x.lineId, parcelId: x.parcelId || '', lot: x.lot, boxes: x.boxes })) })
}
function confirmRefund() { const d = entry(item.value)?.decision; if (d) submit('REFUND', '/refund', { approvedFen: d.amountFen, receiptEventId: d.receiptEventId }, true) }
watch([filter, keyword], () => { listSeq++; loading.value = false; rows.value = []; total.value = 0; listError.value = '查询条件已变化，请重新查询。' }, { flush: 'sync' })
onMounted(() => { if (canQuery) load() })
onBeforeUnmount(() => { listSeq++; viewSeq++ })
</script>
<style scoped>
.heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.heading p,
small {
  color: #647087;
}
.el-form {
  margin: 20px 0;
}
.el-pagination {
  margin-top: 18px;
}
.action {
  border-top: 1px solid #e4e7ee;
  margin-top: 20px;
  padding-top: 8px;
}
.action .el-input,
.action .el-textarea {
  margin: 6px 0;
}
.buttons {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  flex-wrap: wrap;
  margin: 18px 0;
}
.buttons .el-button {
  margin: 0;
}
h3 {
  margin-top: 22px;
}
</style>

<style>
.cocoflash-refund-confirm .el-message-box__message p {
  white-space: pre-line;
  overflow-wrap: anywhere;
}
</style>
