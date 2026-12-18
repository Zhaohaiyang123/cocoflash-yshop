<template>
  <ContentWrap>
    <h2>进货资格审核</h2>
    <p>核对申请资料，已有门店须核对名称和证件号后绑定。</p>
    <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon />
    <el-table :data="rows" v-loading="loading">
      <el-table-column prop="businessName" label="购买主体" />
      <el-table-column label="申请身份"><template #default="{ row }">{{ roleLabel(row.role) }}</template></el-table-column>
      <el-table-column label="状态"><template #default="{ row }">{{ statusLabel(row.state) }}</template></el-table-column>
      <el-table-column prop="updatedAt" label="更新时间" />
      <el-table-column label="操作"><template #default="{ row }"><el-button link type="primary" @click="open(row.id)">查看</el-button></template></el-table-column>
    </el-table>
    <el-pagination v-model:current-page="pageNo" :page-size="20" :total="total" layout="prev, pager, next, total" @current-change="load" />
  </ContentWrap>
  <el-drawer v-model="visible" title="申请资料" size="600px" destroy-on-close>
    <template v-if="item">
      <el-descriptions :column="1" border>
        <el-descriptions-item label="申请身份">{{ roleLabel(item.role) }}</el-descriptions-item>
        <el-descriptions-item label="主体名称">{{ item.businessName }}</el-descriptions-item>
        <el-descriptions-item label="证件号">{{ item.businessCode }}</el-descriptions-item>
        <el-descriptions-item label="联系人">{{ item.contactName }} {{ item.contactPhone }}</el-descriptions-item>
        <el-descriptions-item label="经营范围">{{ item.businessScope }}</el-descriptions-item>
        <el-descriptions-item label="有效期">{{ item.validUntil }}</el-descriptions-item>
        <el-descriptions-item label="状态">{{ statusLabel(item.state) }} {{ item.reason }}</el-descriptions-item>
        <el-descriptions-item label="经营证照"><el-button v-if="item.proofId" link type="primary" @click="showProof()">查看资料（五分钟有效）</el-button><span v-else>未提供</span></el-descriptions-item>
      </el-descriptions>
      <h3>办理记录</h3><p v-for="(h, index) in item.history" :key="index">{{ h.createdAt }} · {{ h.action }} {{ h.reason }}</p>
      <div v-if="item.state === 'PENDING'" v-hasPermi="['member:qualification:review']">
        <h3>审核</h3><p>如为历史门店，请先核对双方主体名称和证件号。</p>
        <el-select v-model="existingSubjectId" clearable placeholder="新主体（不绑定历史档案）" style="width:100%">
          <el-option v-for="a in archiveList" :key="a.id" :label="`${a.businessName} · ${a.businessCode} · ${roleLabel(a.role)}`" :value="a.id" />
        </el-select>
        <div v-if="selectedArchive"><p>历史档案有效期：{{ selectedArchive.validUntil || '未提供' }}；经营范围：{{ selectedArchive.businessScope || '未提供' }}</p><el-button v-if="selectedArchive.proofId" link type="primary" @click="showProof(selectedArchive.proofId)">查看历史档案证照</el-button></div>
        <el-alert v-if="archiveMismatch" title="历史档案的名称、证件号或身份不一致，请人工核对，不能绑定通过。" type="warning" :closable="false" />
        <el-checkbox v-model="verifiedIdentity">已核对主体名称和证件号</el-checkbox><br />
        <el-checkbox v-model="verifiedScope">已核对经营范围和有效期</el-checkbox>
        <el-input v-model="reason" type="textarea" placeholder="退回时填写具体补充原因" />
        <p><el-button type="primary" :loading="saving" @click="decide('APPROVE')">审核通过</el-button><el-button :loading="saving" @click="decide('RETURN')">退回补充</el-button></p>
      </div>
      <div v-if="item.state === 'APPROVED'" v-hasPermi="['member:qualification:review']"><h3>暂停资格</h3><el-input v-model="reason" type="textarea" placeholder="填写暂停原因" /><p><el-button :loading="saving" @click="doSuspend">暂停资格</el-button></p></div>
      <el-alert v-if="detailError" :title="detailError" type="error" :closable="false" show-icon />
    </template>
  </el-drawer>
  <el-dialog v-model="proofVisible" title="申请人资料" width="75%" @closed="clearProof"><iframe v-if="proofUrl" :src="proofUrl" title="申请人资料" style="width:100%;height:70vh;border:0"></iframe></el-dialog>
</template>
<script setup lang="ts">
import * as api from '@/api/member/cocoflash/qualification'
const rows = ref<any[]>([]), total = ref(0), pageNo = ref(1), loading = ref(false), saving = ref(false)
const proofVisible = ref(false), proofUrl = ref('')
const visible = ref(false), item = ref<any>(null), archiveList = ref<any[]>([]), existingSubjectId = ref('')
const verifiedIdentity = ref(false), verifiedScope = ref(false), reason = ref(''), error = ref(''), detailError = ref('')
const roleLabel = (v: string) => ({ STORE: '眼镜店', WHOLESALE: '批发商', RETAIL: '消费者' }[v] || v)
const statusLabel = (v: string) => ({ PENDING: '待审核', NEEDS: '需补充', APPROVED: '已通过', EXPIRED: '已过期', SUSPENDED: '已暂停' }[v] || v)
const selectedArchive = computed(() => archiveList.value.find(x => x.id === existingSubjectId.value))
const archiveMismatch = computed(() => { const a = selectedArchive.value; if (!a || !item.value) return false; const name = (v: string) => String(v || '').normalize('NFKC').trim().replace(/\s+/g, ' ').toLowerCase(); const code = (v: string) => String(v || '').normalize('NFKC').toUpperCase().replace(/[\s-]/g, ''); return name(a.businessName) !== name(item.value.businessName) || code(a.businessCode) !== code(item.value.businessCode) || a.role !== item.value.role })
const message = (e: any) => e?.msg || e?.message || '操作失败，请稍后重试'
async function load() { loading.value = true; error.value = ''; try { const result: any = await api.page(pageNo.value); rows.value = result.list; total.value = result.total } catch (e) { error.value = message(e) } finally { loading.value = false } }
async function open(id: string) { visible.value = true; item.value = null; detailError.value = ''; reason.value = ''; existingSubjectId.value = ''; verifiedIdentity.value = false; verifiedScope.value = false; try { item.value = await api.detail(id); archiveList.value = await api.archives() } catch (e) { detailError.value = message(e); error.value = detailError.value } }
function clearProof() { if (proofUrl.value) URL.revokeObjectURL(proofUrl.value); proofUrl.value = '' }
async function showProof(id = item.value.proofId) { try { const blob = await api.proof(id); if (!['image/png', 'image/jpeg', 'application/pdf'].includes(blob.type)) throw new Error('资料格式不支持查看'); clearProof(); proofUrl.value = URL.createObjectURL(blob); proofVisible.value = true } catch (e) { detailError.value = message(e) } }
onBeforeUnmount(clearProof)
async function decide(decision: string) { detailError.value = ''; if (decision === 'RETURN' && !reason.value.trim()) { detailError.value = '请填写具体补充原因'; return } if (decision === 'APPROVE' && archiveMismatch.value) { detailError.value = '历史档案不匹配，请人工核对'; return } if (decision === 'APPROVE' && (!verifiedIdentity.value || !verifiedScope.value)) { detailError.value = '请先核对身份、经营范围和有效期'; return } saving.value = true; try { await api.review({ id: item.value.id, version: item.value.version, decision, reason: reason.value, existingSubjectId: existingSubjectId.value || null, verifiedIdentity: verifiedIdentity.value, verifiedScope: verifiedScope.value }); await open(item.value.id); await load() } catch (e) { detailError.value = message(e) } finally { saving.value = false } }
async function doSuspend() { if (!reason.value.trim()) { detailError.value = '请填写暂停原因'; return } saving.value = true; try { await api.suspend({ id: item.value.id, version: item.value.version, reason: reason.value }); await open(item.value.id); await load() } catch (e) { detailError.value = message(e) } finally { saving.value = false } }
onMounted(load)
</script>
