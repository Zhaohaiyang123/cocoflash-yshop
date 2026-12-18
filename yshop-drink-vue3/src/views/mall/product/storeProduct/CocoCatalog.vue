<template>
  <div class="catalog">
    <div class="catalog-heading">
      <div
        ><div class="hint">商品管理</div><h2>商品列表</h2
        ><div class="hint">维护商城展示、价格与上架状态 · {{ sourceLabel }}</div></div
      >

    </div>
    <div class="work-tabs"><button :class="{ active: section === 'products' }" @click="section = 'products'">商品列表</button><button :class="{ active: section === 'categories' }" @click="section = 'categories'">分类管理</button></div>
    <section v-if="section === 'products'" class="sync-status" aria-label="同步记录">
      <div><b>{{ sourceLabel }}同步</b>
        <div v-if="syncStatusError">{{ syncStatusError }} <el-button link @click="loadSyncStatus">重试</el-button></div>
        <div v-else-if="syncStatus" class="sync-line">最近一次 {{ syncRunText(syncStatus.lastAttempt) }} · 上次完整读取 {{ syncRunText(syncStatus.lastSuccess) }}</div>
        <div v-else class="sync-line">正在读取同步记录…</div>
      </div>
      <el-button v-if="canSync" :loading="syncing" @click="syncCatalog">同步商品</el-button>
    </section>
    <ContentWrap>
      <el-form v-if="section === 'products'" inline @submit.prevent="search">
        <el-form-item label="搜索"
          ><el-input
            v-model="query.q"
            clearable
            placeholder="名称、货号或条码"
            @keyup.enter="search"
        /></el-form-item>
        <el-form-item label="分类"><el-select v-model="query.category" clearable placeholder="全部分类" style="width: 130px" aria-label="分类">
          <el-option v-for="category in categories" :key="category.id" :label="category.name" :value="category.name" />
        </el-select></el-form-item>
        <el-form-item label="状态"
          ><el-select v-model="query.status" clearable placeholder="全部" style="width: 130px"
            ><el-option
              v-for="(label, key) in statuses"
              :key="key"
              :label="label"
              :value="key" /></el-select
        ></el-form-item>
        <el-form-item v-if="moreFilters" label="问题"
          ><el-input v-model="query.issue" clearable placeholder="问题代码" @keyup.enter="search"
        /></el-form-item>
        <el-form-item
          ><el-button type="primary" native-type="submit">搜索</el-button
          ><el-button @click="reset">重置</el-button><el-button link type="primary" @click="moreFilters = !moreFilters">{{ moreFilters ? '收起筛选' : '更多筛选' }}</el-button></el-form-item
        >
      </el-form>
      <el-alert v-if="pageError" type="error" :closable="false" :title="pageError" show-icon
        ><el-button link @click="loadPage">重试</el-button></el-alert
      >
      <el-alert v-if="syncError" type="error" :closable="false" :title="syncError" show-icon>
        <el-button v-if="canSync" link :disabled="syncing" @click="syncCatalog">重试</el-button>
      </el-alert>
      <div v-if="syncResult" class="sync-result">{{ syncResult }}</div>
      <section v-if="section === 'categories'" class="edit-section">
        <h3>分类与筛选</h3>
        <div class="hint">分类排序数字越小越靠前；筛选项来自该分类商品的实际规格。</div>
        <div v-for="item in categoryDrafts" :key="item.id" class="category-setting">
          <el-input v-model="item.name" :disabled="!canEdit" aria-label="分类名称" style="width: 150px" />
          <el-input-number v-model="item.sort" :disabled="!canEdit" :min="0" :precision="0" aria-label="分类排序" />
          <el-checkbox-group v-model="item.filters" :disabled="!canEdit">
            <el-checkbox v-for="dimension in item.availableFilters" :key="dimension.key" :value="dimension.key">
              {{ dimension.name }}{{ dimension.unit ? ' (' + dimension.unit + ')' : '' }}
            </el-checkbox>
          </el-checkbox-group>
          <el-button v-if="canEdit" :loading="categorySaving === item.id" @click="saveCategory(item)">保存分类与筛选</el-button>
        </div>
        <div v-if="canEdit" class="actions">
          <el-input v-model="newCategoryName" placeholder="新分类名称" aria-label="新分类名称" style="width: 180px" />
          <el-button :loading="categoryCreating" @click="createCategory">新增分类</el-button>
        </div>
        <div v-if="categoryError" role="alert">{{ categoryError }}</div>
      </section>
      <el-table v-if="section === 'products'" v-loading="loading" :data="products" row-key="id">
        <el-table-column type="expand"><template #default="{ row }"><div class="sku-detail"><h3>实际规格与价格</h3><el-table :data="row.skus"><el-table-column label="货品 / 规格" min-width="230"><template #default="{ row: sku }"><b>{{ sku.erpSkuCode }}</b><div class="hint">{{ rowSpecifications(row, sku) }}</div></template></el-table-column><el-table-column v-for="tier in tiers" :key="tier.key" :label="tier.label + '价'"><template #default="{ row: sku }">{{ formatPrice(sku.prices[tier.key]) }}</template></el-table-column><el-table-column label="库存"><template #default="{ row: sku }">{{ stockText(sku.availableBoxes) }}</template></el-table-column><el-table-column label="状态"><template #default="{ row: sku }">{{ sku.published ? '已上架' : '未上架' }}</template></el-table-column></el-table></div></template></el-table-column>
        <el-table-column label="商品" min-width="200"
          ><template #default="{ row }"
            ><div class="product-cell"
              ><el-image
                v-if="imageUrl(row.image)"
                :src="imageUrl(row.image)"
                fit="cover"
                class="product-image"
              /><div v-else class="product-image empty-image">商品</div
              ><div
                ><b>{{ row.displayName }}</b
                ><div class="hint">{{ row.sourceCode }} · {{ row.skus.length }} 个货品</div></div
              ></div
            ></template
          ></el-table-column
        >
        <el-table-column prop="category" label="分类" width="85" />
        <el-table-column v-for="tier in tiers" :key="tier.key" :label="tier.label + '价'" width="95"><template #default="{ row }">{{ priceRange(row, tier.key) }}</template></el-table-column>
        <el-table-column label="库存状态" width="95"
          ><template #default="{ row }">{{ stockSummary(row) }}</template></el-table-column
        >
        <el-table-column label="发布状态" width="95"
          ><template #default="{ row }"
            ><el-tag :type="row.status === 'ON_SALE' ? 'success' : 'warning'">{{
              statuses[row.status] || row.status
            }}</el-tag></template
          ></el-table-column
        >
        <el-table-column label="问题" min-width="105"
          ><template #default="{ row }">{{
            row.issues.length ? `${row.issues.length} 项待检查` : '无问题提示'
          }}</template></el-table-column
        >
        <el-table-column label="操作" width="190"
          ><template #default="{ row }"
            ><el-button v-if="canEdit && row.status !== 'ON_SALE'" link type="primary" :disabled="mutating" @click="listPublication(row, true)">上架</el-button><el-button v-if="canEdit && (row.status === 'ON_SALE' || row.status === 'PARTIAL')" link type="primary" :disabled="mutating" @click="listPublication(row, false)">下架</el-button><el-button link type="primary" :aria-label="`${canEdit ? '编辑' : '查看'} ${row.displayName}`" @click="openProduct(row.id)"
              >{{ canEdit ? '编辑' : '查看' }}</el-button
            ></template
          ></el-table-column
        >
      </el-table>
      <el-pagination
        v-if="section === 'products'"
        class="pagination"
        v-model:current-page="query.pageNo"
        v-model:page-size="query.pageSize"
        :total="total"
        layout="total, prev, pager, next"
        @current-change="loadPage"
      />
    </ContentWrap>

    <el-drawer
      v-model="editorOpen"
      title="编辑商品"
      size="min(1100px, 96%)"
      destroy-on-close
      :before-close="beforeClose"
      @closed="closeEditor"
    >
      <div v-loading="detailLoading" class="editor">
        <el-alert v-if="editorError" type="error" :closable="false" :title="editorError" show-icon>
          <el-button link @click="reloadProduct">重新读取服务端数据</el-button>
        </el-alert>
        <template v-if="product && draft">
          <div class="hint"
            >商城资料可编辑；吉客云货品编号、规格和库存只读。重新读取会放弃未保存的修改。</div
          >
          <el-tabs v-model="editorTab"><el-tab-pane label="基本信息" name="basic"><section class="edit-section"
            ><h3>基本信息</h3
            ><el-form label-position="top" :model="draft" :disabled="!canEdit || mutating || uploading" class="form-grid">
              <el-form-item label="商城展示名称"
                ><el-input v-model="draft.displayName"
              /></el-form-item>
              <el-form-item label="商城分类">
                <el-select v-if="categories.length" v-model="selectedCategoryId" placeholder="选择分类">
                  <el-option v-for="item in categories" :key="item.id" :label="item.name" :value="item.id" />
                </el-select>
                <el-input v-else v-model="draft.category" />
              </el-form-item>

              <el-form-item label="展示排序"
                ><el-input-number v-model="draft.sort" :min="0" :precision="0"
              /></el-form-item>
              <el-form-item label="商品说明" class="full-width"
                ><el-input v-model="draft.description" type="textarea" :rows="2"
              /></el-form-item> </el-form
          ></section>
          <section class="edit-section"
            ><h3>适用资料 / 注册证</h3
            ><div class="hint"
              >{{
                draft.registration.required ? '此商品需要注册资料' : '来源标记为不需要注册资料'
              }}（适用性来自货品资料，只读）</div
            ><el-form label-position="top" :disabled="!canEdit || mutating || uploading" class="form-grid">
              <el-form-item label="注册证号"
                ><el-input v-model="draft.registration.number"
              /></el-form-item>

              <el-form-item label="有效期"
                ><el-date-picker
                  v-model="registrationDate"
                  type="date"
                  value-format="YYYY-MM-DD"
                  clearable
              /></el-form-item> </el-form
          ></section>
          </el-tab-pane><el-tab-pane label="图片与资质" name="media"><section class="edit-section">
            <h3>图片与公开资料</h3>
            <p class="hint">点击图片更换 · 保存修改后生效。公开资料支持图片和 PDF。</p>
            <div class="material-grid"><div v-for="item in materialKinds" :key="item.kind" class="material-row">
              <b>{{ item.label }}</b>
              <label v-if="canEdit" class="material-tile">
                <img v-if="thumbs[item.kind]" :src="thumbs[item.kind]" :alt="item.label" />
                <span v-else>{{ syntheticMaterial(item.kind, draftMaterial(item.kind)) ? '演示资料' : materialId(draftMaterial(item.kind)) ? 'PDF / 资料' : '点击选择资料' }}</span>
                <input type="file" :accept="item.accept" :disabled="mutating || uploading" @change="selectMaterial($event, item.kind)" />
              </label>
              <button v-else class="material-tile" @click="previewMaterial(item.kind, draftMaterial(item.kind))">
                <img v-if="thumbs[item.kind]" :src="thumbs[item.kind]" :alt="item.label" /><span v-else>查看资料</span>
              </button>
              <div v-if="draftMaterial(item.kind) !== currentMaterial(item.kind)">待保存：{{ materialLabel(draftMaterial(item.kind)) }}</div>
              <div class="actions">
                <el-button v-if="previewableMaterial(item.kind, currentMaterial(item.kind))" @click="previewMaterial(item.kind, currentMaterial(item.kind))">查看当前版本</el-button>
                <el-button v-if="materialId(draftMaterial(item.kind)) && draftMaterial(item.kind) !== currentMaterial(item.kind)" @click="previewMaterial(item.kind, draftMaterial(item.kind))">查看待保存资料</el-button>

              </div>
            </div>
            </div><div v-if="materialMessage" role="status">{{ materialMessage }}</div>
          </section>
          </el-tab-pane><el-tab-pane label="销售规格" name="group"><DisplayGroupEditor v-if="product" :key="product.id + ':' + product.version" :product="product" :can-edit="canEdit" :disabled="mutating || uploading" @dirty="groupDirty = $event" @saved="groupSaved" /></el-tab-pane><el-tab-pane label="价格与上下架记录" name="history"><section class="edit-section">
            <el-button v-if="!historyOpen" @click="openHistory">查看价格与上下架记录</el-button><template v-else><h3>价格与上下架记录</h3>
            <div v-if="historyError">{{ historyError }} <el-button link @click="loadHistory">重试</el-button></div>
            <div v-else-if="!historyEntries.length" class="hint">暂无记录</div>
            <div class="history-scroll"><div v-for="entry in historyEntries" :key="entry.id" class="history-entry">
              <b>{{ historyAction(entry.action) }}</b> · 员工 {{ entry.actorId }} · {{ entry.createdAt }}
              <div>版本 {{ entry.previousVersion }} → {{ entry.newVersion }}</div>
              <div v-for="change in historyChanges(entry)" :key="change">{{ change }}</div>
              <el-button v-for="previous in historyMaterials(entry)" :key="previous.url" link @click="previewMaterial(previous.kind, previous.url)">查看之前{{ previous.kind === 'IMAGE' ? '图片' : '注册资料' }}</el-button>
            </div></div><el-pagination layout="prev, pager, next" :total="historyTotal" :page-size="10" :current-page="historyPage" @current-change="changeHistoryPage" /></template>
          </section></el-tab-pane><el-tab-pane label="货品与价格" name="prices">
          <section class="edit-section"
            ><h3>货品与价格</h3
            ><div class="hint"
              >货品编号、规格及库存来自来源系统，仅供查看。库存待查不等于缺货。</div
            >
            <el-table :data="draft.skus" row-key="id" @selection-change="selectSkus">
              <el-table-column v-if="canEdit" type="selection" width="45" />
              <el-table-column label="货品编号 / 规格（只读）" min-width="210"
                ><template #default="{ row }"
                  ><b>{{ row.erpSkuCode }}</b
                  ><div class="hint">{{ specifications(row) }}</div
                  ><div class="hint"
                    >条码：{{ row.barcode || '未提供' }} ·
                    {{ row.active ? '来源启用' : '来源停用' }}</div
                  ></template
                ></el-table-column
              >
              <el-table-column label="可售库存（只读）" width="135"
                ><template #default="{ row }">{{
                  stockText(row.availableBoxes)
                }}</template></el-table-column
              >
              <el-table-column
                v-for="tier in tiers"
                :key="tier.key"
                :label="`${tier.label}价 / 元`"
                width="145"
                ><template #default="{ row }"
                  ><el-input
                    v-model="priceInputs[row.id][tier.key]"
                    :disabled="!canEdit"
                    inputmode="decimal"
                    :label="`${row.erpSkuCode} ${tier.label}价`"
                    placeholder="未设置" /></template
              ></el-table-column>
              <el-table-column label="发布状态" width="100"
                ><template #default="{ row }">{{
                  row.published ? '已上架' : '未上架'
                }}</template></el-table-column
              >
            </el-table>
            <div class="actions"
              ><el-button
                v-hasPermi="['shop:store-product:update']"
                :disabled="!selectedIds.length"
                :loading="mutating"
                @click="changePublication(true)"
                >选中上架</el-button
              ><el-button
                v-hasPermi="['shop:store-product:update']"
                :disabled="!selectedIds.length"
                :loading="mutating"
                @click="changePublication(false)"
                >选中下架</el-button
              ></div
            >
          </section>
          <section class="edit-section"
            ><h3>发布检查</h3
            ><div v-if="allIssues.length" class="issue-list"
              ><div v-for="(issue, index) in allIssues" :key="index"
                >{{ issue.skuId ? `货品 ${skuCode(issue.skuId)}：` : '' }}{{ issue.message }}</div
              ></div
            ><div v-else class="hint">服务端未返回问题提示</div></section
          >
          <section class="edit-section"
            ><h3>顾客身份预览</h3
            ><el-radio-group v-model="previewTier"
              ><el-radio-button
                v-for="tier in tiers"
                :key="tier.key"
                :value="tier.key"
                :label="tier.key"
                >{{ tier.label }}</el-radio-button
              ></el-radio-group
            ><el-alert v-if="previewError" :title="previewError" type="warning" :closable="false" /><el-button v-if="previewError" link type="primary" @click="loadBuyerPreview">重试预览</el-button><div v-if="previewLoading" class="hint">正在读取顾客预览…</div><div class="actions"><el-button @click="openPicker">选规格预览</el-button></div>
            <div v-if="previewBoxCount" class="preview-selection" aria-label="已选货品">
              <div
                v-for="sku in product.skus.filter((item) => previewBoxes[item.id])"
                :key="sku.id"
              >
                {{ specifications(sku) }} · {{ previewBoxes[sku.id] }} 盒
                <el-button link @click="delete previewBoxes[sku.id]">移除</el-button>
              </div>
            </div>
            <div class="hint preview-note"
              >根据最近一次服务端读回展示；实际顾客身份由服务端确定。</div
            ><el-table :data="product.skus"
              ><el-table-column label="货品" min-width="200"
                ><template #default="{ row }">{{ specifications(row) }}</template></el-table-column
              ><el-table-column label="身份价格" width="130"
                ><template #default="{ row }">{{
                  previewPrice(row)
                }}</template></el-table-column
              ><el-table-column label="库存" width="130"
                ><template #default="{ row }">{{
                  stockText(previewSku(row)?.availableBoxes ?? null)
                }}</template></el-table-column
              ><el-table-column label="状态"
                ><template #default="{ row }">{{ previewState(row) }}</template></el-table-column
              ></el-table
            ></section
          >
        </el-tab-pane></el-tabs>
          <div class="editor-footer"
            ><el-button @click="requestClose">关闭</el-button
            ><el-button
              v-if="editorTab !== 'group'" v-hasPermi="['shop:store-product:update']"
              type="primary"
              :loading="mutating"
              :disabled="uploading || groupDirty"
              @click="save"
              >保存修改</el-button
            ></div
          >
        </template>
      </div>
    </el-drawer>
    <el-dialog
      v-model="pickerOpen"
      title="选择商品规格"
      width="min(560px, 94%)"
      append-to-body
      destroy-on-close
    >
      <template v-if="product">
        <div class="hint"
          >{{ product.displayName }} ·
          {{ tiers.find((t) => t.key === previewTier)?.label }}身份预览</div
        >
        <div v-for="dimension in product.dimensions" :key="dimension.key" class="picker-dimension">
          <b>{{ dimension.name }}</b>
          <div v-if="dimensionValues(dimension.key).length === 1" class="fixed-option"
            >{{ dimensionValues(dimension.key)[0] }} {{ dimension.unit }}</div
          >
          <div v-else class="picker-options">
            <el-button
              v-for="value in dimensionValues(dimension.key)"
              :key="value"
              :type="pickerChoices[dimension.key] === value ? 'primary' : 'default'"
              :disabled="!isCompatible(dimension.key, value)"
              :aria-pressed="pickerChoices[dimension.key] === value"
              @click="chooseValue(dimension.key, value)"
              >{{ value }} {{ dimension.unit }}</el-button
            >
          </div>
        </div>
        <div v-if="chosenSku" class="picker-summary"
          ><b>{{ chosenSku.erpSkuCode }}</b> · {{ previewPrice(chosenSku) }} ·
          {{ stockText(previewSku(chosenSku)?.availableBoxes ?? null) }}<br />{{ previewState(chosenSku) }}</div
        >
        <div v-else class="hint">请选择完整规格；不能搭配的选项不可选。再次点击已选项可取消。</div>
        <el-alert v-if="pickerError" :title="pickerError" type="warning" :closable="false" />
        <div class="actions"
          ><label
            >盒数
            <el-input-number
              v-model="pickerQuantity"
              :min="1"
              :max="(chosenSku && previewSku(chosenSku)?.availableBoxes) || 1"
              :precision="0"
              size="small"
          /></label>
          <el-button
            type="primary"
            :disabled="!chosenSku || previewState(chosenSku) !== '可选购'"
            @click="addPreview"
            >确认选货</el-button
          >
        </div>
        <div class="hint preview-note"
          >仅演示选货，不提交订单或占用库存。已选 {{ previewBoxCount }} 盒。</div
        >
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, reactive, ref, watch, onUnmounted } from 'vue'
import { parseMoney } from '@/utils/cocoMoney.mjs'
import { ElMessageBox } from 'element-plus'
import DisplayGroupEditor from './DisplayGroupEditor.vue'
import * as api from '@/api/mall/product/cocoflash'
import type { CatalogProduct, CatalogSku, Prices, MaterialKind, SyncRun, HistoryEntry, CatalogCategory } from '@/api/mall/product/cocoflash'
import { CACHE_KEY, useCache } from '@/hooks/web/useCache'
const section = ref<'products' | 'categories'>('products')
const moreFilters = ref(false)
type Tier = keyof Prices
const tiers: { key: Tier; label: string }[] = [
  { key: 'retailFen', label: '零售' },
  { key: 'storeFen', label: '门店' },
  { key: 'wholesaleFen', label: '批发' }
]
const statuses: Record<string, string> = {
  DRAFT: '待完善',
  ON_SALE: '已上架',
  PARTIAL: '部分上架',
  OFF_SALE: '已下架'
}
const categories = ref<CatalogCategory[]>([])
const categoryDrafts = ref<CatalogCategory[]>([])
const selectedCategoryId = ref<number | null>(null)
const categoryError = ref('')
const categorySaving = ref<number | null>(null)
const categoryCreating = ref(false)
const newCategoryName = ref('')
async function createCategory() {
  if (!canEdit || categoryCreating.value || !newCategoryName.value.trim()) return
  categoryCreating.value = true
  try {
    await api.createCategory(newCategoryName.value.trim())
    newCategoryName.value = ''
    await loadCategories()
  } catch (error) {
    categoryError.value = `分类创建失败：${errorText(error)}`
  } finally {
    categoryCreating.value = false
  }
}
async function loadCategories() {
  try {
    categories.value = await api.categories()
    categoryDrafts.value = categories.value.map(item => ({
      ...item,
      filters: [...item.filters],
      availableFilters: item.availableFilters.map(dimension => ({ ...dimension }))
    }))
    categoryError.value = ''
  } catch (error) {
    categoryError.value = `分类读取失败：${errorText(error)}`
  }
}
async function saveCategory(item: CatalogCategory) {
  if (!canEdit || categorySaving.value != null) return
  categorySaving.value = item.id
  try {
    await api.updateCategory({ id: item.id, version: item.version, name: item.name, sort: item.sort, filters: item.filters })
    await Promise.all([loadCategories(), loadPage()])
  } catch (error) {
    categoryError.value = `分类保存失败：${errorText(error)}`
  } finally {
    categorySaving.value = null
  }
}
const query = reactive({ pageNo: 1, pageSize: 10, q: '', category: '', status: '', issue: '' })
const products = ref<CatalogProduct[]>([]),
  total = ref(0),
  loading = ref(false),
  syncing = ref(false),
  syncResult = ref(''),
  pageError = ref(''),
  syncError = ref('')
const syncStatus = ref<api.SyncStatus | null>(null)
const syncStatusError = ref('')
const editorTab = ref('basic'), groupDirty = ref(false)
const thumbs = reactive<Record<MaterialKind, string>>({ IMAGE: '', REGISTRATION: '' })
let thumbGeneration = 0
async function refreshThumbs() {
  const generation = ++thumbGeneration, id = activeProductId.value
  for (const kind of ['IMAGE', 'REGISTRATION'] as MaterialKind[]) {
    if (thumbs[kind].startsWith('blob:')) URL.revokeObjectURL(thumbs[kind])
    thumbs[kind] = ''
  }
  for (const kind of ['IMAGE', 'REGISTRATION'] as MaterialKind[]) {
    const url = draftMaterial(kind), mid = materialId(url)
    if (!id || !url) continue
    if (!mid) { thumbs[kind] = imageUrl(url); continue }
    try {
      const blob = await api.material(mid, id, kind)
      if (generation !== thumbGeneration || activeProductId.value !== id) return
      if (blob instanceof Blob && blob.type.startsWith('image/')) thumbs[kind] = URL.createObjectURL(blob)
    } catch { if (generation === thumbGeneration) materialMessage.value = '图片读取失败，请重试查看资料' }
  }
}
watch(editorTab, (tab) => { if (tab === 'history') openHistory(); else { historyGeneration++; historyOpen.value = false } })
onUnmounted(() => { thumbGeneration++; for (const value of Object.values(thumbs)) if (value.startsWith('blob:')) URL.revokeObjectURL(value) })
const historyOpen = ref(false), historyPage = ref(1), historyTotal = ref(0), historyAnchor = ref<string | undefined>()
let historyGeneration = 0
const historyEntries = ref<HistoryEntry[]>([])
const historyError = ref('')
const materialMessage = ref('')
const uploading = ref(false)
let editorGeneration = 0
const materialKinds: { kind: MaterialKind; label: string; accept: string }[] = [
  { kind: 'IMAGE', label: '商品图片', accept: 'image/jpeg,image/png' },
  { kind: 'REGISTRATION', label: '公开注册资料', accept: 'image/jpeg,image/png,application/pdf' }
]
const activeProductId = ref<number | null>(null)
const editorError = ref(''),
  editorOpen = ref(false),
  detailLoading = ref(false),
  mutating = ref(false)
const product = ref<CatalogProduct | null>(null),
  draft = ref<CatalogProduct | null>(null)
watch(() => [activeProductId.value, draft.value?.image, draft.value?.registration.documentUrl], () => refreshThumbs())
const priceInputs = ref<Record<number, Record<Tier, string>>>({}),
  selectedIds = ref<number[]>([]),
  previewTier = ref<Tier>('retailFen')
const permissions = useCache().wsCache.get(CACHE_KEY.USER)?.permissions || []
const canEdit = permissions.includes('*:*:*') || permissions.includes('shop:store-product:update')
const canSync = permissions.includes('*:*:*') || permissions.includes('shop:store-product:create')
const sourceLabel = computed(() => {
  if (syncStatus.value?.source === 'local-synthetic') return '本地模拟货源'
  if (syncStatus.value?.source === 'jackyun-test-company-0002') return '吉客云隔离测试货源'
  return '商品货源'
})
const registrationDate = computed<string>({
  get: () => draft.value?.registration.validUntil || '',
  set: (value) => {
    if (draft.value) draft.value.registration.validUntil = value || null
  }
})
const pickerOpen = ref(false)
const pickerChoices = ref<Record<string, string>>({})
const pickerQuantity = ref(1)
const pickerError = ref('')
const previewBoxes = ref<Record<number, number>>({})
function clearPreviewSelection() {
  previewBoxes.value = {}
  pickerChoices.value = {}
  pickerQuantity.value = 1
  pickerError.value = ''
  pickerOpen.value = false
}
const previewRows = ref<api.BuyerPreviewSku[]>([]), previewError = ref(''), previewLoading = ref(false)
let previewGeneration = 0
const previewRoles: Record<Tier, 'RETAIL' | 'STORE' | 'WHOLESALE'> = { retailFen: 'RETAIL', storeFen: 'STORE', wholesaleFen: 'WHOLESALE' }
function previewSku(s: CatalogSku) { return previewRows.value.find(x => String(x.id) === String(s.id)) }
async function loadBuyerPreview() {
  const generation = ++previewGeneration
  previewRows.value = []; previewError.value = ''; previewLoading.value = true
  const id = product.value?.id, role = previewRoles[previewTier.value]
  if (!id) { previewLoading.value = false; return }
  try {
    const result = await api.buyerPreview(role)
    if (generation !== previewGeneration) return
    if (!Array.isArray(result)) throw new Error('返回格式不正确')
    previewRows.value = result.flatMap(p => p.skus || [])
  } catch (error) { if (generation === previewGeneration) previewError.value = `顾客预览读取失败：${errorText(error)}` }
  finally { if (generation === previewGeneration) previewLoading.value = false }
}
watch(previewTier, () => { clearPreviewSelection(); loadBuyerPreview() }, { flush: 'sync' })
watch(() => product.value?.id, () => { loadBuyerPreview() })
const previewBoxCount = computed(() => Object.values(previewBoxes.value).reduce((a, b) => a + b, 0))
const chosenSku = computed(() => {
  if (!product.value || product.value.dimensions.some((d) => !pickerChoices.value[d.key]))
    return null
  const matches = product.value.skus.filter((s) =>
    product.value!.dimensions.every((d) => s.values[d.key] === pickerChoices.value[d.key])
  )
  return matches.length === 1 ? matches[0] : null
})
function dimensionValues(key: string) {
  return [...new Set((product.value?.skus || []).map((s) => s.values[key]).filter(Boolean))]
}
function isCompatible(key: string, value: string) {
  return (product.value?.skus || []).some(
    (s) =>
      s.values[key] === value &&
      Object.entries(pickerChoices.value).every(([k, v]) => k === key || s.values[k] === v)
  )
}
function chooseValue(key: string, value: string) {
  if (pickerChoices.value[key] === value) delete pickerChoices.value[key]
  else pickerChoices.value[key] = value
}
function openPicker() {
  pickerChoices.value = {}
  product.value?.dimensions.forEach((d) => {
    const values = dimensionValues(d.key)
    if (values.length === 1) pickerChoices.value[d.key] = values[0]
  })
  pickerQuantity.value = 1
  pickerError.value = ''
  pickerOpen.value = true
}
function addPreview() {
  const sku = chosenSku.value
  if (
    !sku ||
    previewState(sku) !== '可选购' ||
    pickerQuantity.value < 1 ||
    pickerQuantity.value > (previewSku(sku)?.availableBoxes ?? 0)
  )
    return
  if ((previewBoxes.value[sku.id] || 0) + pickerQuantity.value > (previewSku(sku)?.availableBoxes ?? 0)) {
    pickerError.value = '已选盒数加本次盒数超过显示库存，请调整。'
    return
  }
  previewBoxes.value[sku.id] = (previewBoxes.value[sku.id] || 0) + pickerQuantity.value
  pickerOpen.value = false
}
const allIssues = computed(() => {
  if (!product.value) return []
  const seen = new Set<string>()
  return [...product.value.issues, ...product.value.skus.flatMap((s) => s.issues)].filter(
    (issue) => {
      const key = `${issue.skuId}:${issue.code}:${issue.message}`
      if (seen.has(key)) return false
      seen.add(key)
      return true
    }
  )
})
function errorText(error: unknown) {
  if (error instanceof Error && error.message) return error.message
  if (typeof error === 'string' && error !== 'error') return error
  return '操作未完成，请查看服务端提示；数据可能已变化，请重新读取后重试。'
}
function imageUrl(path: string) {
  if (!/^\/app-api\/product\/cocoflash\/(?:image\/[abcd]\.jpg|material\/[0-9a-f]{32})$/.test(path || '')) return ''
  try { return new URL(path, import.meta.env.VITE_BASE_URL || location.origin).href }
  catch { return '' }
}

function moneyInput(fen: number | null) {
  return fen == null ? '' : (fen / 100).toFixed(2)
}
function formatPrice(fen: number | null) {
  return fen == null ? '未设置' : `¥${moneyInput(fen)}`
}
function stockText(stock: number | null) {
  return stock == null ? '库存待查' : stock === 0 ? '确认缺货' : `${stock} 盒`
}
function priceRange(p: CatalogProduct, tier: Tier) {
  const values = p.skus.map((s) => s.prices[tier]).filter((n): n is number => n != null)
  if (!values.length) return '未设置'
  const low = Math.min(...values), high = Math.max(...values)
  return low === high ? formatPrice(low) : `${formatPrice(low)} – ${formatPrice(high)}`
}
function rowSpecifications(p: CatalogProduct, s: CatalogSku) {
  return p.dimensions.map((d) => `${d.name}：${s.values[d.key] || '缺失'}${d.unit && s.values[d.key] ? ' ' + d.unit : ''}`).join(' · ') || '无规格信息'
}
function stockSummary(p: CatalogProduct) {
  if (!p.skus.length || p.skus.every((s) => s.availableBoxes == null)) return '库存待查'
  if (p.skus.some((s) => s.availableBoxes == null)) return '部分库存待查'
  const total = p.skus.reduce((sum, s) => sum + (s.availableBoxes || 0), 0)
  return total === 0 ? '确认售罄' : `${total} 盒`
}
function specifications(s: CatalogSku) {
  return (
    product.value?.dimensions
      .map(
        (d) =>
          `${d.name}：${s.values[d.key] || '缺失'}${d.unit && s.values[d.key] ? ` ${d.unit}` : ''}`
      )
      .join(' · ') || '无规格信息'
  )
}
function skuCode(id: number) {
  return product.value?.skus.find((s) => s.id === id)?.erpSkuCode || String(id)
}
function previewPrice(s: CatalogSku) { const current = previewSku(s); return current ? formatPrice(current.priceFen) : '不可预览' }
function previewState(s: CatalogSku) {
  if (previewLoading.value) return '正在读取顾客预览'
  if (previewError.value) return '顾客预览读取失败'
  const current = previewSku(s)
  if (!current) return '当前顾客不可见，请检查上架及商品资料'
  return current.buyable ? '可选购' : current.reason || '暂不可选购'
}
function materialId(url: string): string {
  return /^\/app-api\/product\/cocoflash\/material\/([0-9a-f]{32})$/.exec(url || '')?.[1] || ''
}
function syntheticMaterial(kind: MaterialKind, url: string): boolean {
  return kind === 'IMAGE'
    ? /^\/app-api\/product\/cocoflash\/image\/[abcd]\.jpg$/.test(url || '')
    : url === '/app-api/product/cocoflash/demo-document' || url === '/app-api/product/cocoflash/demo-document.txt'
}
function previewableMaterial(kind: MaterialKind, url: string): boolean {
  return !!materialId(url) || syntheticMaterial(kind, url)
}
function materialLabel(url: string) {
  if (!url) return '未设置'
  return materialId(url) ? '已保存的资料' : '原有演示资料'
}
function currentMaterial(kind: MaterialKind) {
  return kind === 'IMAGE' ? product.value?.image || '' : product.value?.registration.documentUrl || ''
}
function draftMaterial(kind: MaterialKind) {
  return kind === 'IMAGE' ? draft.value?.image || '' : draft.value?.registration.documentUrl || ''
}
function historyAction(action: string) {
  return ({ PRESENTATION: '商品资料与价格', PUBLICATION: '上下架' } as Record<string, string>)[action] || action
}
function historyChanges(entry: HistoryEntry): string[] {
  const changes: string[] = []
  const before = entry.before || {}, after = entry.after || {}
  const fields: Record<string, string> = { displayName: '展示名称', description: '商品说明', image: '商品图片', category: '分类', sort: '排序', registration: '注册资料' }
  for (const [key, label] of Object.entries(fields)) {
    if (JSON.stringify(before[key]) !== JSON.stringify(after[key])) {
      const show = (value: unknown) => key === 'image' ? materialLabel(String(value || '')) :
        key === 'registration' ? JSON.stringify(value || {}) : String(value ?? '未设置')
      changes.push(`${label}：${show(before[key])} → ${show(after[key])}`)
    }
  }
  const oldSkus = Array.isArray(before.skus) ? before.skus as CatalogSku[] : []
  const newSkus = Array.isArray(after.skus) ? after.skus as CatalogSku[] : []
  for (const sku of newSkus) {
    const old = oldSkus.find((item) => item.id === sku.id)
    if (!old) continue
    if (old.published !== sku.published) changes.push(`${sku.erpSkuCode}：${old.published ? '已上架' : '未上架'} → ${sku.published ? '已上架' : '未上架'}`)
    for (const tier of tiers) {
      if (old.prices?.[tier.key] !== sku.prices?.[tier.key]) changes.push(`${sku.erpSkuCode} ${tier.label}价：${formatPrice(old.prices?.[tier.key] ?? null)} → ${formatPrice(sku.prices?.[tier.key] ?? null)}`)
    }
  }
  return changes.length ? changes : ['无展示、价格或上架变化']
}
function historyMaterials(entry: HistoryEntry) {
  const before = entry.before || {}
  const registration = before.registration as Record<string, unknown> | undefined
  const candidates = [
    { kind: 'IMAGE' as MaterialKind, url: before.image },
    { kind: 'REGISTRATION' as MaterialKind, url: registration?.documentUrl }
  ]
  return candidates.filter((item): item is { kind: MaterialKind; url: string } =>
    typeof item.url === 'string' && !!materialId(item.url))
}
async function loadHistory() {
  const id = activeProductId.value, generation = ++historyGeneration
  if (!id || !historyOpen.value) return
  historyError.value = ''
  historyEntries.value = []
  const scroll = document.querySelector('.history-scroll')
  if (scroll) scroll.scrollTop = 0
  try {
    const result = await api.historyPage(id, historyPage.value, 10, historyAnchor.value)
    if (generation !== historyGeneration || activeProductId.value !== id) return
    historyAnchor.value = result.anchor
    historyEntries.value = result.list
    historyTotal.value = result.total
  } catch (error) {
    if (generation === historyGeneration) historyError.value = `记录读取失败：${errorText(error)}`
  }
}
function openHistory() { historyOpen.value = true; historyPage.value = 1; historyAnchor.value = undefined; loadHistory() }
function changeHistoryPage(page: number) { historyPage.value = page; loadHistory() }
async function listPublication(row: CatalogProduct, published: boolean) {
  if (!canEdit || mutating.value) return
  const skuIds = row.skus.filter(s => s.published !== published).map(s => s.id)
  if (!skuIds.length) return
  mutating.value = true
  try {
    await ElMessageBox.confirm(`确认${published ? '上架' : '下架'} ${row.displayName}？`, '商品上下架')
    await api.publication({ id: row.id, version: row.version, skuIds, published })
    await loadPage()
  } catch (error) {
    if (error !== 'cancel' && error !== 'close') {
      let message = errorText(error)
      try {
        const fresh = await api.detail(row.id)
        if (fresh.version !== row.version) message = '商品已被修改，请查看刷新后的资料再操作。'
        else if (published) {
          const causes = fresh.skus.filter(s => skuIds.includes(s.id)).flatMap(s =>
            s.issues.filter(i => !['RETAIL_PRICE_MISSING', 'STORE_PRICE_MISSING', 'WHOLESALE_PRICE_MISSING'].includes(i.code))
              .map(i => `${s.erpSkuCode}：${i.message}`))
          if (causes.length) message = [...new Set(causes)].join('；')
        }
        await loadPage()
      } catch { message += '；最新商品资料读取失败，请重试。' }
      await ElMessageBox.alert(message, '商品上下架失败')
    }
  } finally { mutating.value = false }
}
async function groupSaved() { groupDirty.value = false; await Promise.all([loadPage(), loadBuyerPreview()]) }
async function loadSyncStatus() {
  syncStatusError.value = ''
  try { syncStatus.value = await api.syncStatus() }
  catch (error) { syncStatus.value = null; syncStatusError.value = `同步记录读取失败：${errorText(error)}` }
}
function syncRunText(run: SyncRun | null) {
  if (!run) return '暂无记录'
  const affected = run.affected?.length ? ` · 受影响：${run.affected.join('、')}` : ''
  const states: Record<string, string> = { SUCCESS: '完成', COMPLETE: '完成', FAILED: '失败', RUNNING: '进行中', PARTIAL: '部分完成' }
  const raw = run.completedAt || run.startedAt
  const date = new Date(/[zZ]|[+-]\d\d:\d\d$/.test(raw) ? raw : raw.replace(' ', 'T') + 'Z')
  const time = Number.isNaN(date.getTime()) ? raw : date.toLocaleString('zh-CN', { timeZone: 'Asia/Shanghai', hour12: false }) + '（北京时间）'
  return `${time} · ${states[run.state] || '状态待核实'} ${run.reason || ''}${affected}`
}
async function selectMaterial(event: Event, kind: MaterialKind) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file || !product.value || !draft.value || !canEdit || mutating.value || uploading.value) return
  const id = product.value.id
  const version = product.value.version
  const generation = editorGeneration
  const allowed = kind === 'IMAGE' ? ['image/jpeg', 'image/png'] : ['image/jpeg', 'image/png', 'application/pdf']
  if (!allowed.includes(file.type) || file.size === 0 || file.size > 5 * 1024 * 1024) {
    materialMessage.value = '文件格式不支持或超过 5 MB，请重新选择'
    return
  }
  uploading.value = true
  materialMessage.value = '正在检查文件…'
  try {
    const result = await api.uploadMaterial(id, version, kind, file)
    if (activeProductId.value !== id || !draft.value || product.value?.version !== version || generation !== editorGeneration) return
    if (result.kind !== kind || !materialId(result.url) || materialId(result.url) !== result.id || !allowed.includes(result.mediaType)) throw new Error('服务端返回的资料不符合要求')
    if (kind === 'IMAGE') draft.value.image = result.url
    else draft.value.registration.documentUrl = result.url
    materialMessage.value = '文件已检查，请保存商品以使用此资料'
  } catch (error) {
    if (generation === editorGeneration) materialMessage.value = `资料上传失败：${errorText(error)}`
  } finally { uploading.value = false }
}
async function previewMaterial(kind: MaterialKind, url: string) {
  const id = materialId(url), productId = activeProductId.value
  if (!productId) return
  if (syntheticMaterial(kind, url)) {
    const origin = new URL(import.meta.env.VITE_BASE_URL || location.origin, location.origin)
    window.open(new URL(url, origin).href, '_blank', 'noopener,noreferrer')
    return
  }
  if (!id) return
  try {
    const blob = await api.material(id, productId, kind)
    if (activeProductId.value !== productId) return
    if (!(blob instanceof Blob) || !['image/jpeg', 'image/png', 'application/pdf'].includes(blob.type)) throw new Error('不支持的资料类型')
    const objectUrl = URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = objectUrl
    link.target = '_blank'
    link.rel = 'noopener noreferrer'
    link.click()
    window.setTimeout(() => URL.revokeObjectURL(objectUrl), 60000)
  } catch (error) { materialMessage.value = `资料读取失败：${errorText(error)}` }
}

async function loadPage() {
  loading.value = true
  pageError.value = ''
  try {
    const result = await api.page({ ...query })
    products.value = result.list
    total.value = result.total
  } catch (error) {
    pageError.value = errorText(error)
  } finally {
    loading.value = false
  }
}
function search() {
  query.pageNo = 1
  loadPage()
}
function reset() {
  Object.assign(query, { pageNo: 1, q: '', category: '', status: '', issue: '' })
  loadPage()
}
async function syncCatalog() {
  if (!canSync || syncing.value) return
  syncing.value = true
  syncResult.value = ''
  syncError.value = ''
  try {
    const result = await api.sync()
    syncResult.value = `${sourceLabel.value}同步完成：${result.products} 款商品、${result.skus} 个货品；${result.issues} 项问题`
    await Promise.all([loadPage(), loadCategories()])
  } catch (error) {
    syncError.value = `${sourceLabel.value}同步失败：${errorText(error)}`
  } finally {
    syncing.value = false
    await loadSyncStatus()
  }
}
function applyProduct(data: CatalogProduct) {
  product.value = data
  draft.value = structuredClone(data)
  selectedCategoryId.value = data.categoryId ?? categories.value.find(item => item.name === data.category)?.id ?? null
  priceInputs.value = Object.fromEntries(
    data.skus.map((s) => [
      s.id,
      {
        retailFen: moneyInput(s.prices.retailFen),
        storeFen: moneyInput(s.prices.storeFen),
        wholesaleFen: moneyInput(s.prices.wholesaleFen)
      }
    ])
  )
  selectedIds.value = []
  clearPreviewSelection()
  loadBuyerPreview()
}
async function openProduct(id: number) {
  const generation = ++editorGeneration
  historyGeneration++; historyOpen.value = false; historyPage.value = 1; historyAnchor.value = undefined; editorTab.value = 'basic'
  historyEntries.value = []
  historyError.value = ''
  materialMessage.value = ''
  activeProductId.value = id
  editorOpen.value = true
  detailLoading.value = true
  editorError.value = ''
  product.value = null
  draft.value = null
  try {
    const data = await api.detail(id)
    if (generation !== editorGeneration) return
    applyProduct(data)
  } catch (error) {
    if (generation === editorGeneration) editorError.value = `读取失败：${errorText(error)}`
  } finally {
    if (generation === editorGeneration) detailLoading.value = false
  }
}
async function reloadProduct() {
  if (!activeProductId.value) return
  try {
    await ElMessageBox.confirm('重新读取将放弃未保存的修改，继续吗？', '重新读取')
  } catch {
    return
  }
  await openProduct(activeProductId.value)
}
async function beforeClose(done: () => void) {
  if (mutating.value || uploading.value) return
  if (isDirty()) {
    try { await ElMessageBox.confirm('还有未保存的修改，确定关闭吗？', '关闭商品编辑') }
    catch { return }
  }
  done()
}
function requestClose() { beforeClose(() => { editorOpen.value = false }) }
function closeEditor() {
  editorGeneration++
  historyGeneration++
  groupDirty.value = false
  activeProductId.value = null
  product.value = null
  draft.value = null
  selectedIds.value = []
  editorError.value = ''
  historyEntries.value = []
  historyError.value = ''
  materialMessage.value = ''
}
function selectSkus(rows: CatalogSku[]) {
  selectedIds.value = rows.map((row) => row.id)
}
function isDirty() {
  if (groupDirty.value) return true
  if (selectedCategoryId.value !== (product.value?.categoryId ?? categories.value.find(item => item.name === product.value?.category)?.id ?? null)) return true
  if (!draft.value || !product.value) return false
  const current = draft.value
  const original = product.value
  return (
    (['displayName', 'description', 'image', 'category', 'sort', 'registration'] as const).some(
      (key) => JSON.stringify(current[key]) !== JSON.stringify(original[key])
    ) ||
    original.skus.some((s) =>
      tiers.some((t) => priceInputs.value[s.id][t.key] !== moneyInput(s.prices[t.key]))
    )
  )
}
async function readBack(id: number) {
  try {
    applyProduct(await api.detail(id))
    editorError.value = ''
    await Promise.all([loadPage(), loadHistory()])
  } catch (error) {
    editorError.value = `操作已提交，但读取结果失败，请重新读取：${errorText(error)}`
  }
}
async function save() {
  if (!draft.value || !product.value || mutating.value || uploading.value || !canEdit) return
  const data = draft.value
  let prices: ({ skuId: number } & Prices)[]
  try {
    prices = data.skus.map((s) => {
      const v = priceInputs.value[s.id]
      try {
        return {
          skuId: s.id,
          retailFen: parseMoney(v.retailFen),
          storeFen: parseMoney(v.storeFen),
          wholesaleFen: parseMoney(v.wholesaleFen)
        }
      } catch (error) {
        throw new Error(`${s.erpSkuCode}：${errorText(error)}`)
      }
    })
  } catch (error) {
    editorError.value = errorText(error)
    return
  }
  mutating.value = true
  editorError.value = ''
  try {
    await api.presentation({
      id: data.id,
      version: product.value.version,
      displayName: data.displayName,
      description: data.description,
      image: data.image,
      category: data.category,
      categoryId: selectedCategoryId.value,
      sort: data.sort,
      registration: data.registration,
      prices
    })
    await readBack(data.id)
  } catch (error) {
    editorError.value = `保存失败：${errorText(error)}`
  } finally {
    mutating.value = false
  }
}
async function changePublication(published: boolean) {
  if (!product.value || !selectedIds.value.length || mutating.value || uploading.value || !canEdit) return
  if (isDirty()) {
    editorError.value = '请先保存修改，再操作上架或下架。'
    return
  }
  mutating.value = true
  editorError.value = ''
  try {
    await api.publication({
      id: product.value.id,
      version: product.value.version,
      skuIds: selectedIds.value,
      published
    })
    await readBack(product.value.id)
  } catch (error) {
    editorError.value = `${published ? '上架' : '下架'}失败：${errorText(error)}`
  } finally {
    mutating.value = false
  }
}
loadCategories()
loadPage()
loadSyncStatus()
</script>

<style scoped>
.catalog { color: #272946; }
.work-tabs { display:flex; gap:24px; margin: 0 0 10px; border-bottom:1px solid #e5e6f0; }
.work-tabs button { border:0; background:none; padding:12px 2px; color:#73758e; cursor:pointer; }
.work-tabs button.active { color:#5145c8; font-weight:700; border-bottom:3px solid #6558df; }
.sku-detail { padding:18px 26px; background:#f8f8fd; }
.catalog :deep(.el-button--primary) { --el-button-bg-color:#5c50d4; --el-button-border-color:#5c50d4; }
.catalog :deep(.el-table th.el-table__cell) { background:#f7f7fc; color:#777990; }
.catalog :deep(.el-card) { border-radius:14px; }

.sync-status { display:flex; justify-content:space-between; align-items:center; gap:12px; padding:12px 18px; margin:0 0 14px; background:#fff; border:1px solid #e5e6ef; border-radius:10px; color:#272946; }
.sync-line { color:#626b83; font-size:12px; margin-top:4px; }
.material-row, .history-entry { padding: 12px; margin: 10px 0; background: #f5f6fa; line-height: 1.8; }
.catalog :deep(.el-form-item) { margin-bottom:12px; }
.catalog :deep(.el-table__cell) { padding:7px 0; }

.history-entry code { white-space: pre-wrap; overflow-wrap: anywhere; }
.upload-label { display: inline-flex; gap: 8px; align-items: center; color: #6745d9; }

.preview-selection {
  margin-top: 12px;
  color: #345e50;
  line-height: 2;
}
.picker-dimension {
  margin: 18px 0;
}
.picker-options {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 8px;
}
.picker-options :deep(.el-button + .el-button) {
  margin-left: 0;
}
.fixed-option {
  margin-top: 8px;
  color: #567a69;
}
.picker-summary {
  padding: 12px;
  background: #f1f8f4;
  line-height: 1.8;
}

.catalog-heading {
  display: flex;
  justify-content: space-between;
  align-items: end;
  gap: 16px;
  margin: 0 0 10px;
}
h2 {
  margin: 5px 0;
  font-size: 24px;
}
h3 {
  margin: 0 0 16px;
  font-size: 16px;
}
.hint {
  color: #637089;
  font-size: 12px;
  line-height: 1.6;
}
.product-cell {
  display: flex;
  align-items: center;
  gap: 12px;
}
.product-image {
  width: 52px;
  height: 52px;
  border-radius: 8px;
  flex-shrink: 0;
}
.empty-image {
  display: grid;
  place-items: center;
  background: #edf5f0;
  color: #7a9b8d;
  font-size: 12px;
}
.pagination {
  justify-content: flex-end;
  margin-top: 16px;
}
.sync-result {
  color: #367b66;
  margin: 12px 0;
}
.editor {
  padding-bottom: 20px;
}
.edit-section {
  margin: 24px 0;
  padding: 20px;
  border: 1px solid #e6eeea;
  border-radius: 10px;
}
.form-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 0 20px;
}
.full-width {
  grid-column: 1 / -1;
}
.actions {
  margin-top: 15px;
}
.category-setting {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
  padding: 10px 0;
  border-bottom: 1px solid #e6eeea;
}
.issue-list {
  padding: 12px;
  color: #965b1d;
  background: #fff6e9;
  line-height: 1.8;
}
.preview-note {
  margin: 10px 0;
}
.editor-footer {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
}
@media (max-width: 700px) {
  .catalog-heading {
    align-items: flex-start;
  }
  .form-grid {
    grid-template-columns: 1fr;
  }
  .full-width {
    grid-column: auto;
  }
  .edit-section {
    padding: 12px;
  }
}
.history-scroll{max-height:320px;overflow-y:auto}.material-tile{width:150px;height:110px;border:1px solid #e5e7f1;border-radius:8px;display:flex;align-items:center;justify-content:center;cursor:pointer;background:#fff}.material-tile img{width:100%;height:100%;object-fit:contain}.material-tile input{position:absolute;width:1px;height:1px;opacity:0;pointer-events:none}.material-grid{display:flex;flex-wrap:wrap;gap:16px}.material-row{flex:1 1 240px;min-width:0}
.edit-section { background:#fff; border:1px solid #eceef5; border-radius:12px; padding:20px; margin:16px 0; }
.editor :deep(.el-tabs__item.is-active){color:#6153c9}.editor :deep(.el-tabs__active-bar){background:#6153c9}
</style>
