<template>
  <ContentWrap>
    <h2>结算设置</h2>
    <p>当前为本机测试规则。新订单使用当前配置，旧订单保留原来的金额和运费。</p>
    <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon />
    <el-alert v-if="!rule && !loading && !error" title="尚未设置批发门槛和运费，结算规则尚未生效。" type="warning" :closable="false" />
    <el-descriptions v-loading="loading" title="当前生效" :column="1" border>
      <el-descriptions-item label="批发整单最低盒数">{{ rule ? `${rule.wholesaleMinimum} 盒` : '未设置' }}</el-descriptions-item>
      <el-descriptions-item label="默认运费">{{ rule ? `¥${money(rule.freightFen)} / 单` : '未设置' }}</el-descriptions-item>
      <el-descriptions-item label="质量问题退货期限">{{ rule ? `${rule.procurementReturnDays} 天` : '未设置（默认 7 天）' }}</el-descriptions-item>
      <el-descriptions-item label="规则版本">{{ rule ? `第 ${rule.version} 版` : '尚未生效' }}</el-descriptions-item>
      <el-descriptions-item label="最近修改">{{ rule ? `${new Date(rule.updatedAt).toLocaleString()} · 员工 ${rule.updatedBy}` : '暂无' }}</el-descriptions-item>
    </el-descriptions>
    <p>眼镜店和批发客户共用质量问题退货期限。签收当天可以申请，次日算第 1 天。已有订单保留原期限，零售不受影响。</p>
    <p>门店买 1 盒可结算。批发统计本次选中且可购买的盒数。</p>
    <h3>修改记录</h3>
    <el-table :data="history"><el-table-column prop="version" label="版本" /><el-table-column label="退货天数"><template #default="scope">{{ scope.row.procurementReturnDays ?? '历史记录未保存' }}</template></el-table-column><el-table-column prop="updatedBy" label="修改员工" /><el-table-column prop="updatedAt" label="修改时间" /></el-table>
    <el-button v-hasPermi="['infra:config:update']" type="primary" :disabled="!loaded || saving" @click="edit">编辑结算规则</el-button>
    <el-button :loading="loading" :disabled="saving" @click="load">重新读取</el-button>
  </ContentWrap>
  <el-dialog v-model="visible" title="编辑结算规则" width="min(520px, 92vw)" :show-close="!saving" :close-on-click-modal="!saving" :close-on-press-escape="!saving">
    <el-form label-position="top" :disabled="saving">
      <el-form-item label="批发整单最低盒数"><el-input v-model="minimum" placeholder="正整数，单位：盒" /></el-form-item>
      <el-form-item label="默认运费"><el-input v-model="freight" placeholder="人民币元，最多两位小数" /></el-form-item>
      <el-form-item label="质量问题退货期限"><el-input v-model="days" placeholder="正整数，单位：天" /></el-form-item>
      <p>签收当天也可申请，仅适用于质量问题。已有订单保留原期限。</p>
    </el-form>
    <p>编辑版本：{{ editVersion ? `第 ${editVersion} 版` : '尚未生效' }}。其他人已更新时，请重新读取。</p>
    <el-alert v-if="editError" :title="editError" type="error" :closable="false" />
    <template #footer><el-button :disabled="saving" @click="visible = false">取消</el-button><el-button type="primary" :loading="saving" @click="save">核对并保存</el-button></template>
  </el-dialog>
</template>
<script setup lang="ts">
import request from '@/config/axios'
import { ElMessageBox } from 'element-plus'
const rule = ref<any>(null), loading = ref(false), saving = ref(false), visible = ref(false)
const history = ref<any[]>([])
const loaded = ref(false), editVersion = ref(0), originalDays = ref(7)
const ruleUrl = '/order/cocoflash/rule'
let readSequence = 0
const minimum = ref(''), freight = ref(''), days = ref('7'), error = ref(''), editError = ref('')
const money = (fen: number) => `${Math.floor(fen / 100)}.${String(fen % 100).padStart(2, '0')}`
const message = (e: any) => e?.msg || e?.message || '操作失败，请重新读取'
async function load() {
  const sequence = ++readSequence
  loading.value = true
  error.value = ''
  try {
    const [current, records] = await Promise.all([
      request.get({ url: ruleUrl }), request.get({ url: ruleUrl + '/history' })
    ])
    if (sequence !== readSequence) return
    if ((current?.version ?? 0) < (rule.value?.version ?? 0) ||
        (records.length && records[0].version !== current?.version)) {
      error.value = '结算规则与修改记录不同步，请重新读取'
      return
    }
    rule.value = current
    history.value = records
    loaded.value = true
  } catch (e) {
    if (sequence === readSequence) error.value = message(e)
  } finally {
    if (sequence === readSequence) loading.value = false
  }
}
function edit() {
  if (!loaded.value || saving.value) return
  editVersion.value = rule.value?.version ?? 0
  originalDays.value = rule.value?.procurementReturnDays ?? 7
  minimum.value = rule.value ? String(rule.value.wholesaleMinimum) : ''
  freight.value = rule.value ? money(rule.value.freightFen) : ''
  days.value = String(originalDays.value)
  editError.value = ''
  visible.value = true
}
async function save() {
  if (saving.value || !visible.value) return
  const m = minimum.value.trim(), f = freight.value.trim(), d = days.value.trim()
  if (!/^[1-9]\d*$/.test(d) || Number(d) > 2147483647) { editError.value = '退货期限请输入有效的正整数天数'; return }
  if (!/^[1-9]\d*$/.test(m) || Number(m) > 2147483647 || !/^\d+(\.\d{1,2})?$/.test(f)) { editError.value = '请填写正整数盒数和最多两位小数的运费'; return }
  const [yuan, fraction = ''] = f.split('.'); const cents = Number(yuan) * 100 + Number((fraction + '00').slice(0, 2))
  if (!Number.isSafeInteger(cents) || cents > 2147483647) { editError.value = '运费超出范围'; return }
  const version = editVersion.value
  saving.value = true
  editError.value = ''
  try {
    try {
      await ElMessageBox.confirm(
        `批发最低 ${m} 盒，默认运费 ¥${money(cents)}。进货质量问题退货期限：${originalDays.value} 天 → ${d} 天。仅对新建的眼镜店和批发订单生效，旧订单保留原期限，零售不受影响。`,
        '核对结算规则', { confirmButtonText: '确认保存', cancelButtonText: '返回修改' }
      )
    } catch { return }
    if (version !== (rule.value?.version ?? 0)) {
      editError.value = '结算规则已变更，请取消编辑后重新读取'
      return
    }
    const saved = await request.put({
      url: ruleUrl, data: { version, wholesaleMinimum: Number(m), freightFen: cents, procurementReturnDays: Number(d) }
    })
    if (saved.version >= (rule.value?.version ?? 0)) {
      rule.value = saved
      history.value = [saved, ...history.value.filter(row => row.version !== saved.version)]
    }
    visible.value = false
    await load()
  } catch (e) {
    editError.value = message(e)
  } finally {
    saving.value = false
  }
}
onMounted(load)
</script>
