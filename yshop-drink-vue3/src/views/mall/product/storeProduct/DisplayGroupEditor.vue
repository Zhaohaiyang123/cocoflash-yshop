<template>
  <div class="group-editor" v-loading="loading">
    <div class="heading"
      ><div><h3>销售维度</h3><p>设置顾客看到的规格，并绑定已有吉客云货品。</p></div
      ><el-button v-if="canEdit" :disabled="disabled" @click="addDimension"
        >＋ 添加维度</el-button
      ></div
    >
    <el-alert v-if="error" :title="error" type="warning" :closable="false" show-icon />
    <div v-for="(dimension, i) in dimensions" :key="dimension.key" class="dimension">
      <div class="dimension-head"
        ><el-input
          v-model="dimension.name"
          placeholder="维度名称"
          :disabled="!editable"
          @input="changed"
        /><el-input
          v-model="dimension.unit"
          placeholder="单位（选填）"
          :disabled="!editable"
          @input="changed"
        /><el-button v-if="editable" @click="addValue(i)">＋ 添加值</el-button
        ><el-button v-if="editable" link @click="move(i, -1)" :disabled="i === 0">上移</el-button
        ><el-button v-if="editable" link @click="move(i, 1)" :disabled="i === dimensions.length - 1"
          >下移</el-button
        ><el-button v-if="editable" link type="danger" @click="removeDimension(i)"
          >删除</el-button
        ></div
      >
      <div class="values"
        ><el-tag
          v-for="(value, j) in dimension.values"
          :key="value"
          :closable="editable"
          @close="removeValue(i, j)"
          @click="editable && renameValue(i, j)"
          >{{ value }} <span v-if="editable">✎</span></el-tag
        ></div
      >
    </div>
    <div class="heading"
      ><div><h3>关联吉客云货品与 SKU</h3><p>原始规格、条码、库存和价格由原货品提供。</p></div
      ><el-button v-if="editable" @click="openSearch">＋ 添加吉客云货品</el-button></div
    >
    <el-table :data="skuRows" border
      ><el-table-column label="货品 / SKU" min-width="155"
        ><template #default="{ row }"
          >{{ row.product.displayName }}<br />{{ row.sku.erpSkuCode }}</template
        ></el-table-column
      ><el-table-column label="原始规格 / 条码" min-width="155"
        ><template #default="{ row }"
          >{{ original(row.sku.values) }}<br />{{ row.sku.barcode || '无条码' }}</template
        ></el-table-column
      ><el-table-column label="库存" width="80"
        ><template #default="{ row }">{{
          row.sku.availableBoxes ?? '待核实'
        }}</template></el-table-column
      ><el-table-column label="零售 / 门店 / 批发" width="150"
        ><template #default="{ row }"
          >{{ price(row.sku.prices.retailFen) }} / {{ price(row.sku.prices.storeFen) }} /
          {{ price(row.sku.prices.wholesaleFen) }}</template
        ></el-table-column
      ><el-table-column
        v-for="d in dimensions"
        :key="d.key"
        :label="d.name || '未命名'"
        min-width="125"
        ><template #default="{ row }"
          ><el-select
            :model-value="assignments[row.sku.id]?.[d.key] || ''"
            :disabled="!editable"
            placeholder="未绑定"
            @change="setAssignment(row.sku.id, d.key, String($event))"
            ><el-option
              v-for="v in d.values"
              :key="v"
              :label="v"
              :value="v" /></el-select></template></el-table-column
      ><el-table-column v-if="editable" label="操作" width="75"
        ><template #default="{ row }"
          ><el-button v-if="row.product.id !== anchor" link @click="removeProduct(row.product.id)"
            >移出</el-button
          ></template
        ></el-table-column
      ></el-table
    >
    <div class="preview"
      ><h3>顾客选择预览</h3><p>展示已绑定货品，包括尚未上架的规格。</p
      ><div v-for="d in dimensions" :key="d.key"
        ><strong>{{ d.name }}</strong
        ><div class="values"
          ><el-button
            v-for="v in d.values"
            :key="v"
            size="small"
            :type="selection[d.key] === v ? 'primary' : 'default'"
            :disabled="!possible(d.key, v)"
            @click="selection[d.key] = selection[d.key] === v ? '' : v"
            >{{ v }}{{ d.unit }}</el-button
          ></div
        ></div
      ><p v-if="selected"
        >{{ selected.sku.published ? '已上架' : '未上架' }} ·
        {{ price(selected.sku.prices.retailFen) }} · 库存
        {{ selected.sku.availableBoxes ?? '待核实' }} · {{ selected.sku.erpSkuCode }}</p
      ><p v-else>请选择已绑定的完整组合</p
      ><el-button link @click="selection = {}">重置选择</el-button></div
    >
    <div class="actions" v-if="canEdit"
      ><span v-if="problem" class="problem">{{ problem }}</span
      ><el-button :disabled="disabled || loading" @click="reload(false)">重新读取</el-button
      ><el-button v-if="configured" :disabled="disabled || loading" @click="clearGroup"
        >解除归组</el-button
      ><el-button type="primary" :disabled="!editable || !!problem || !dirty" @click="save"
        >保存规格</el-button
      ></div
    >
    <el-dialog v-model="searchOpen" title="添加吉客云货品" width="680px" append-to-body
      ><div class="search"
        ><el-input
          v-model="searchText"
          placeholder="搜索商品名称或货号"
          @keyup.enter="search(1)"
        /><el-button @click="search(1)">搜索</el-button></div
      ><el-table :data="candidates" v-loading="searching"
        ><el-table-column prop="displayName" label="商品" /><el-table-column
          prop="sourceCode"
          label="货品号"
        /><el-table-column label="操作" width="100"
          ><template #default="{ row }"
            ><el-button
              link
              :disabled="products.some((p) => p.id === row.id)"
              @click="addProduct(row)"
              >添加</el-button
            ></template
          ></el-table-column
        ></el-table
      ><el-pagination
        v-if="searchTotal > 10"
        layout="prev, pager, next"
        :total="searchTotal"
        :page-size="10"
        :current-page="searchPage"
        @current-change="search($event)"
    /></el-dialog>
  </div>
</template>
<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessageBox } from 'element-plus'
import * as api from '@/api/mall/product/cocoflash'
import type { CatalogProduct, CatalogSku, DisplayDimension } from '@/api/mall/product/cocoflash'
const props = defineProps<{ product: CatalogProduct; canEdit: boolean; disabled: boolean }>()
const emit = defineEmits<{ (e: 'saved'): void; (e: 'dirty', value: boolean): void }>()
const products = ref<CatalogProduct[]>([]),
  dimensions = ref<DisplayDimension[]>([]),
  assignments = ref<Record<number, Record<string, string>>>({}),
  version = ref(0),
  anchor = ref(0),
  configured = ref(false),
  savedProducts = ref<{ id: number; version: number }[]>([])
const selection = ref<Record<string, string>>({}),
  loading = ref(false),
  dirty = ref(false),
  error = ref(''),
  searchOpen = ref(false),
  searching = ref(false),
  searchText = ref(''),
  searchPage = ref(1),
  searchTotal = ref(0),
  candidates = ref<CatalogProduct[]>([])
let generation = 0,
  searchGeneration = 0
const editable = computed(() => props.canEdit && !props.disabled && !loading.value)
const skuRows = computed(() =>
  products.value.flatMap((product) =>
    product.skus.filter((sku) => sku.active).map((sku) => ({ product, sku }))
  )
)
const problem = computed(() => {
  if (!dimensions.value.length) return '请添加销售维度'
  if (
    dimensions.value.some(
      (d) => !d.name.trim() || !d.values.length || new Set(d.values).size !== d.values.length
    )
  )
    return '请填写维度名称和规格值'
  if (new Set(dimensions.value.map((d) => d.name.trim())).size !== dimensions.value.length)
    return '维度名称不能重复'
  if (!skuRows.value.length) return '没有可绑定的货品'
  const seen = new Set<string>()
  for (const row of skuRows.value) {
    const values = assignments.value[row.sku.id] || {}
    const tuple = dimensions.value.map((d) => values[d.key])
    if (tuple.some((v, i) => !v || !dimensions.value[i].values.includes(v)))
      return `请绑定 ${row.sku.erpSkuCode} 的全部规格`
    const key = JSON.stringify(tuple)
    if (seen.has(key)) return '规格组合重复，请调整'
    seen.add(key)
  }
  return ''
})
const selected = computed(() => {
  if (problem.value || dimensions.value.some((d) => !selection.value[d.key])) return null
  const matched = skuRows.value.filter((r) =>
    dimensions.value.every((d) => assignments.value[r.sku.id]?.[d.key] === selection.value[d.key])
  )
  return matched.length === 1 ? matched[0] : null
})
function possible(key: string, value: string) {
  return skuRows.value.some((r) =>
    dimensions.value.every((d) =>
      d.key === key
        ? assignments.value[r.sku.id]?.[key] === value
        : !selection.value[d.key] || assignments.value[r.sku.id]?.[d.key] === selection.value[d.key]
    )
  )
}
function changed() {
  dirty.value = true
  selection.value = {}
  emit('dirty', true)
}
function price(n: number | null) {
  return n == null ? '未设置' : `¥${(n / 100).toFixed(2)}`
}
function original(values: CatalogSku['values']) {
  const labels: Record<string, string> = {
    color: '颜色',
    colour: '颜色',
    power: '光度',
    period: '周期',
    diameter: '直径',
    specification: '规格',
    basecurve: '基弧',
    base_curve: '基弧',
    packaging: '包装'
  }
  return (
    Object.entries(values || {})
      .map(([k, v]) => `${labels[k.toLowerCase()] || k}: ${v}`)
      .join(' / ') || '无规格'
  )
}
async function reload(force = false) {
  if (dirty.value && !force) {
    try {
      await ElMessageBox.confirm('重新读取会放弃未保存的规格，继续吗？', '重新读取')
    } catch {
      return
    }
  }
  const run = ++generation,
    id = props.product.id
  loading.value = true
  error.value = ''
  try {
    const data = await api.displayGroup(id)
    if (run !== generation || props.product.id !== id) return
    configured.value = data.dimensions.length > 0 && data.assignments.length > 0
    savedProducts.value = data.products.map((p) => ({ id: p.id, version: p.version }))
    version.value = data.version
    anchor.value = data.id
    products.value = data.products
    dimensions.value = data.dimensions.map((d) => ({ ...d, values: [...d.values] }))
    assignments.value = Object.fromEntries(data.assignments.map((a) => [a.skuId, { ...a.values }]))
    selection.value = {}
    dirty.value = false
    emit('dirty', false)
  } catch (e) {
    if (run === generation) error.value = '规格读取失败，请重新读取。'
  } finally {
    if (run === generation) loading.value = false
  }
}
watch(
  () => props.product.id,
  () => {
    generation++
    dirty.value = false
    emit('dirty', false)
    void reload(true)
  },
  { immediate: true }
)
async function promptValue(title: string, value = '') {
  try {
    const r = await ElMessageBox.prompt(title, '销售规格', {
      inputValue: value,
      inputValidator: (v: string) => !!v.trim() || '请输入内容'
    })
    return r.value.trim()
  } catch {
    return ''
  }
}
function addDimension() {
  let i = 1
  while (dimensions.value.some((d) => d.key === `d${i}`)) i++
  dimensions.value.push({ key: `d${i}`, name: '', unit: '', values: [] })
  changed()
}
async function addValue(i: number) {
  const v = await promptValue('添加规格值')
  if (!v) return
  if (dimensions.value[i].values.includes(v)) {
    error.value = '规格值不能重复'
    return
  }
  dimensions.value[i].values.push(v)
  error.value = ''
  changed()
}
async function renameValue(i: number, j: number) {
  const d = dimensions.value[i],
    old = d.values[j],
    v = await promptValue('修改规格值', old)
  if (!v || v === old) return
  if (d.values.includes(v)) {
    error.value = '规格值不能重复'
    return
  }
  d.values[j] = v
  for (const a of Object.values(assignments.value)) if (a[d.key] === old) a[d.key] = v
  changed()
}
function removeValue(i: number, j: number) {
  const d = dimensions.value[i],
    v = d.values[j]
  d.values.splice(j, 1)
  for (const a of Object.values(assignments.value)) if (a[d.key] === v) delete a[d.key]
  changed()
}
function removeDimension(i: number) {
  const [d] = dimensions.value.splice(i, 1)
  for (const a of Object.values(assignments.value)) delete a[d.key]
  changed()
}
function move(i: number, delta: number) {
  const j = i + delta
  if (j < 0 || j >= dimensions.value.length) return
  ;[dimensions.value[i], dimensions.value[j]] = [dimensions.value[j], dimensions.value[i]]
  changed()
}
function setAssignment(id: number, key: string, value: string) {
  assignments.value[id] = { ...(assignments.value[id] || {}), [key]: value }
  changed()
}
function openSearch() {
  searchOpen.value = true
  void search(1)
}
async function search(page = 1) {
  const run = ++searchGeneration
  searching.value = true
  try {
    const r = await api.page({ pageNo: page, pageSize: 10, q: searchText.value })
    if (run !== searchGeneration) return
    candidates.value = r.list
    searchTotal.value = r.total
    searchPage.value = page
  } catch {
    if (run === searchGeneration) error.value = '商品搜索失败，请重试。'
  } finally {
    if (run === searchGeneration) searching.value = false
  }
}
function addProduct(p: CatalogProduct) {
  if (products.value.some((x) => x.id === p.id)) return
  products.value.push(p)
  searchOpen.value = false
  changed()
}
function removeProduct(id: number) {
  const p = products.value.find((x) => x.id === id)
  if (!p || id === anchor.value) return
  products.value = products.value.filter((x) => x.id !== id)
  for (const sku of p.skus) delete assignments.value[sku.id]
  changed()
}
async function save() {
  if (!editable.value || problem.value) return
  const run = generation,
    id = props.product.id
  loading.value = true
  error.value = ''
  try {
    await api.saveDisplayGroup({
      id: anchor.value,
      version: version.value,
      products: products.value.map((p) => ({ id: p.id, version: p.version })),
      dimensions: dimensions.value,
      assignments: skuRows.value.map((r) => ({
        skuId: r.sku.id,
        values: assignments.value[r.sku.id]
      }))
    })
    if (run !== generation || id !== props.product.id) return
    dirty.value = false
    emit('dirty', false)
    emit('saved')
    await reload(true)
  } catch {
    if (run === generation) error.value = '保存失败，商品可能已变化，请重新读取后重试。'
  } finally {
    if (run === generation) loading.value = false
  }
}
async function clearGroup() {
  if (!editable.value) return
  try {
    await ElMessageBox.confirm(
      dirty.value
        ? '解除归组会放弃尚未保存的规格。各货品将按原商品展示，继续吗？'
        : '解除归组后，各货品将按原商品展示。继续吗？',
      '解除归组'
    )
  } catch {
    return
  }
  const run = generation,
    id = props.product.id
  loading.value = true
  try {
    await api.saveDisplayGroup({
      id: anchor.value,
      version: version.value,
      products: savedProducts.value,
      dimensions: [],
      assignments: []
    })
    if (run !== generation) return
    dirty.value = false
    emit('dirty', false)
    emit('saved')
    await reload(true)
  } catch {
    if (run === generation) error.value = '解除失败，商品可能已变化，请重新读取后重试。'
  } finally {
    if (run === generation) loading.value = false
  }
}
</script>
<style scoped>
.group-editor {
  color: #303449;
}
.heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  margin: 24px 0 16px;
}
.heading h3,
.preview h3 {
  margin: 0;
  font-size: 16px;
}
.heading p,
.preview p {
  color: #788096;
  font-size: 13px;
}
.dimension {
  padding: 14px 0;
  border-bottom: 1px solid #eeeff5;
}
.dimension-head,
.search {
  display: flex;
  align-items: center;
  gap: 8px;
}
.dimension-head :deep(.el-input) {
  max-width: 180px;
}
.values {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin: 10px 0 15px;
}
.values :deep(.el-tag) {
  cursor: pointer;
  border-radius: 18px;
  padding: 0 12px;
}
.preview {
  margin-top: 24px;
  padding: 20px;
  border-radius: 12px;
  background: #f7f7fc;
}
.actions {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 10px;
  margin-top: 20px;
}
.problem {
  color: #a65c23;
  margin-right: auto;
}
.search {
  margin-bottom: 14px;
}
</style>
