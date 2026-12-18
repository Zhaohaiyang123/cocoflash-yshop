<template>
  <ContentWrap>
    <h2>待核实进货资格</h2><p>已收款的原订单暂停自动交仓。请核对当前资格后处理。</p>
    <el-alert v-if="error" :title="error" type="error" :closable="false" />
    <el-table :data="rows" v-loading="loading">
      <el-table-column prop="orderNo" label="原订单号" min-width="190" />
      <el-table-column label="下单身份"><template #default="{ row }">{{ role(row.snapshot?.role) }}</template></el-table-column>
      <el-table-column label="原单金额"><template #default="{ row }">{{ amount(row.snapshot?.totalFen) }}</template></el-table-column>
      <el-table-column label="状态"><template #default="{ row }">{{ state(row.state) }}</template></el-table-column>
      <el-table-column prop="reason" label="原因" min-width="180" />
      <el-table-column label="操作"><template #default="{ row }"><el-button link type="primary" @click="open(row.orderNo)">查看原单</el-button></template></el-table-column>
    </el-table>
    <el-pagination v-model:current-page="pageNo" :page-size="20" :total="total" layout="prev, pager, next, total" @current-change="load" />
  </ContentWrap>
  <el-drawer v-model="visible" title="核实原订单" size="650px">
    <el-alert v-if="detailError" :title="detailError" type="error" :closable="false" />
    <template v-if="detail">
      <el-descriptions :column="1" border>
        <el-descriptions-item label="原订单号">{{ detail.order.orderNo }}</el-descriptions-item>
        <el-descriptions-item label="下单身份">{{ role(detail.order.snapshot?.role) }}</el-descriptions-item>
        <el-descriptions-item label="原订单金额">{{ amount(detail.order.snapshot?.totalFen) }}</el-descriptions-item>
        <el-descriptions-item label="付款时间">{{ detail.order.paidAt ? new Date(detail.order.paidAt).toLocaleString() : '待核实' }}</el-descriptions-item>
        <el-descriptions-item label="交仓">{{ detail.order.handoffNo || '尚无交仓记录' }}</el-descriptions-item>
        <el-descriptions-item label="退款状态">{{ refundLabel(detail.order.refundState) }}</el-descriptions-item>
        <el-descriptions-item label="库存释放状态">{{ inventoryLabel(detail.order.inventoryReleaseState) }}</el-descriptions-item>
        <el-descriptions-item label="当前状态">{{ state(detail.order.state) }} · {{ detail.order.reason }}</el-descriptions-item>
        <el-descriptions-item label="当前资格"><template v-if="detail.subjects.length"><span v-for="s in detail.subjects" :key="s.id">{{ s.business_name }} · {{ role(s.buyer_role) }} · {{ subjectState(s.state) }} · 有效期 {{ date(s.valid_until) }} · 资格编号 {{ s.id }}</span></template><span v-else>未找到当前资格</span></el-descriptions-item>
      </el-descriptions>
      <h3>办理记录</h3><p v-if="!detail.reviews.length">暂无记录</p><p v-for="(r, i) in detail.reviews" :key="i">{{ r.created_at }} · 员工 {{ r.actor_id }} · {{ r.decision }} · {{ r.reason }}</p>
      <div v-if="detail.order.state === 'QUALIFICATION_HOLD'"><h3>核实决定</h3><el-input v-model="reason" type="textarea" placeholder="填写核实原因（必填）" maxlength="500" show-word-limit /><p><el-button :loading="saving" @click="decide('ALLOW')">资格有效，继续交仓</el-button><el-button :loading="saving" type="danger" plain @click="decide('CANNOT_FULFILL')">无法履行，处理退款</el-button></p></div>
      <el-button :loading="saving" @click="refreshOriginal">刷新原单处理进度</el-button>
    </template>
  </el-drawer>
</template>
<script setup lang="ts">
import request from '@/config/axios'
import { ElMessageBox } from 'element-plus'
const rows=ref<any[]>([]), total=ref(0), pageNo=ref(1), loading=ref(false), saving=ref(false), visible=ref(false), detail=ref<any>(null), reason=ref(''), error=ref(''), detailError=ref('')
const role=(v:string) => ({STORE:'眼镜店',WHOLESALE:'批发商',RETAIL:'消费者'}[v] || v || '待核实')
const state=(v:string) => ({QUALIFICATION_HOLD:'待核实资格',REVIEW_ALLOWED:'已核实，待交仓',REFUND_PENDING:'退款或释放待核实',REFUNDED:'已退款并释放'}[v] || v)
const amount=(v:number) => v == null ? '待核实' : `¥${Math.floor(v/100)}.${String(v%100).padStart(2,'0')}`
const date=(v:any) => v == null ? '未提供' : (typeof v === 'number' ? new Date(v).toLocaleDateString() : String(v))
const subjectState=(v:string) => ({ACTIVE:'启用（请核对有效期）',SUSPENDED:'已暂停'}[v] || v || '待核实')
const refundLabel=(v:string) => ({SUCCESS:'退款成功',PENDING:'退款处理中'}[v] || v || '暂无退款记录')
const inventoryLabel=(v:string) => ({LOCKED:'库存仍被锁定',RELEASED:'已释放',UNKNOWN:'待核实'}[v] || v || '暂无释放记录')
const message=(e:any) => e?.msg || e?.message || '操作失败，请重新读取'
async function load() { loading.value=true; error.value=''; try { const r:any=await request.get({url:'/order/cocoflash/payment/qualification-review/page',params:{pageNo:pageNo.value,pageSize:20}}); rows.value=r.list; total.value=r.total } catch(e) { error.value=message(e) } finally { loading.value=false } }
async function open(orderNo:string) { visible.value=true; detailError.value=''; try { detail.value=await request.get({url:'/order/cocoflash/payment/qualification-review/detail',params:{orderNo}}) } catch(e) { detail.value=null; detailError.value=message(e) } }
async function decide(decision:string) { if(!reason.value.trim()) { detailError.value='请填写核实原因'; return } try { await ElMessageBox.confirm(decision === 'ALLOW' ? '确认当前资格有效，继续处理原单？' : '确认无法履行，开始处理原单退款？','确认决定',{confirmButtonText:'确认',cancelButtonText:'取消'}) } catch { return }; saving.value=true; detailError.value=''; const no=detail.value.order.orderNo; try { await request.post({url:'/order/cocoflash/payment/qualification-review',data:{orderNo:no,decision,reason:reason.value}}); reason.value=''; await open(no); await load() } catch(e) { detailError.value=message(e) } finally { saving.value=false } }
async function refreshOriginal() { const no=detail.value.order.orderNo; if (!detail.value.reviews.length) { await open(no); return }; saving.value=true; try { await request.post({url:'/order/cocoflash/payment/qualification-review/refresh',params:{orderNo:no}}); await open(no); await load() } catch(e) { detailError.value=message(e) } finally { saving.value=false } }
onMounted(load)
</script>
