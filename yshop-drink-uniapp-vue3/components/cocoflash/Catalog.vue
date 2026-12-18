<template>
  <view class="catalog">
    <view class="header">
      <view class="brand">CocoFlash <text class="brand-caption">可可闪电</text><button size="mini" class="store-link" @tap="openStore">门店资质</button></view>
      <view class="identity">{{ identity }}</view>
      <input v-model="query" class="search" placeholder="搜索商品或分类" aria-label="搜索商品或分类" />
    </view>
    <view v-if="loading" class="state">正在加载商品…</view>
    <view v-else-if="error" class="state">{{ error }} <button size="mini" @tap="load">重试</button></view>
    <view v-else-if="categoryError" class="category-warning">{{ categoryError }} <button size="mini" @tap="load">重试</button></view>
    <view class="shop" :class="{ 'shop-hidden': loading || !!error }">
      <scroll-view scroll-y class="categories">
        <button v-for="item in categories" :key="item.key" class="category" :class="{active: category.key === item.key}" @tap="changeCategory(item)">{{ item.label }}</button>
      </scroll-view>
      <scroll-view scroll-y class="goods">
        <view class="section-title">{{ category.label }}</view>
        <view v-if="filterDimensions.length" class="filters">
          <view v-for="d in filterDimensions" :key="d.key" class="filter-line">
            <text class="filter-name">{{ dimensionName(d) }}</text>
            <button v-for="value in d.values" :key="value" size="mini" class="filter-option" :class="{chosen: (filters[d.key] || []).includes(value)}" @tap="toggleFilter(d.key, value)">{{ value }}{{ d.unit ? ' ' + d.unit : '' }}</button>
          </view>
          <button v-if="hasFilters" size="mini" class="clear" @tap="filters = {}">清除筛选</button>
        </view>
        <view v-if="!visible.length" class="empty">暂无符合条件的商品</view>
        <view v-for="product in visible" :key="product.id" class="item">
          <image v-if="imageUrl(product.image)" :src="imageUrl(product.image)" class="image" mode="aspectFill" />
          <view v-else class="image placeholder">商品图片待补充</view>
          <view class="item-body">
            <view class="name">{{ product.displayName }}</view>
            <view class="description">{{ product.description || '暂无商品说明' }}</view><view class="stock">{{ productStock(product) }}</view>
            <view class="item-bottom"><text class="money">{{ productPrice(product) }}</text><button size="mini" class="primary" @tap="openProduct(product)">选规格</button></view>
          </view>
        </view>
      </scroll-view>
    </view>
    <view v-if="confirmation" class="cart-notice">{{ confirmation }}</view>
    <view class="bottom"><text>已选 {{ cartCount }} 盒 · 参考 {{ cartTotal == null ? '待核对' : money(cartTotal) }}</text><button size="mini" class="primary" @tap="openCart">购物车 →</button></view>
    <view v-if="storeOpen" class="overlay">
      <view class="modal" role="dialog" aria-label="门店与经营资质">
        <view class="modal-head">
          <view class="modal-name">门店与经营资质</view>
          <button size="mini" class="close" aria-label="关闭门店资质" @tap="closeStore">×</button>
        </view>
        <view class="modal-body">
          <view v-if="storeLoading" class="state">正在读取门店资料…</view>
          <view v-else-if="storeError" class="state">{{ storeError }} <button size="mini" @tap="openStore">重试</button></view>
          <view v-else-if="store" class="registration">
            <view>{{ store.operator }}</view>
            <view>营业时间：{{ store.hours }}</view>
            <view>联系与投诉：{{ store.contact }}</view>
            <view v-for="certificate in store.certificates" :key="certificate.fileId" class="registration-content">
              <view>{{ certificate.name }}　{{ certificate.number }}</view>
              <button size="mini" class="registration-button" @tap="viewStoreFile(certificate.fileId)">查看经营证照</button>
            </view>
          </view>
          <view v-else class="state">暂无已公布的门店资料。</view>
        </view>
      </view>
    </view>
    <view v-if="product" class="overlay">
      <view class="modal" role="dialog" aria-label="选择商品规格">
        <view class="modal-head"><view class="modal-name">{{ product.displayName }}</view><button size="mini" class="close" aria-label="关闭" @tap="closeProduct">×</button></view>
        <view class="modal-body">
          <view class="description">{{ product.description || '暂无商品说明' }}</view><view class="stock">{{ productStock(product) }}</view>
          <view v-if="product.registration" class="registration">
            <view class="registration-title">商品注册资料</view>
            <view>注册证号：{{ product.registration.number || '暂未提供' }}</view>
            <view v-if="product.registration.validUntil">有效期至：{{ product.registration.validUntil }}</view>
            <button size="mini" class="registration-button" @tap="openRegistration">{{ registrationError ? '重试查看资料' : '查看注册资料' }}</button>
            <button v-if="registrationText || registrationError || registrationLoading" size="mini" class="registration-button" @tap="resetRegistration">关闭资料</button>
            <view v-if="registrationLoading">正在读取资料…</view>
            <view v-if="registrationError" class="registration-error">{{ registrationError }}</view>
            <view v-if="registrationText" class="registration-content">{{ registrationText }}</view>
          </view>
          <view v-for="d in product.dimensions || []" :key="d.key" class="dimension">
            <view class="dimension-name">{{ dimensionName(d) }}</view>
            <text v-if="valuesFor(product,d.key).length === 1" class="fixed">{{ displayValue(valuesFor(product,d.key)[0], d.unit) }}</text>
            <view v-else class="options"><button v-for="value in valuesFor(product,d.key)" :key="value" size="mini" class="option" :class="{chosen: choices[d.key] === value, unavailable: !possible(product, choices, d.key, value)}" :disabled="!possible(product, choices, d.key, value)" @tap="choose(d.key, value)">{{ displayValue(value, d.unit) }}</button></view>
          </view>
          <button size="mini" class="clear" @tap="choices = initialChoices(product)">重新选择</button>
          <view class="selection-info"><text class="money">{{ sku ? money(sku.priceFen) : '请选择完整规格' }}</text><text>{{ stockText(sku) }}</text></view>
          <view v-if="sku && blocker" class="blocker">{{ blocker }}</view>
          <view class="quantity"><text>盒数</text><button size="mini" class="quantity-button" aria-label="减少盒数" :disabled="quantity <= 1" @tap="quantity--">−</button><text>{{ quantity }}</text><button size="mini" class="quantity-button" aria-label="增加盒数" :disabled="!sku || !!blocker || quantity >= sku.availableBoxes" @tap="quantity++">＋</button></view>
        </view>
        <button class="confirm" :class="{blocked: !sku || !!blocker || quantity > sku.availableBoxes}" :disabled="!sku || !!blocker || quantity > sku.availableBoxes" @tap="confirmSelection">加入购物车</button>
      </view>
    </view>
  </view>
  <view v-if="cartOpen" class="cart-shade" @tap="closeCart" @touchmove.stop.prevent><view class="cart-sheet" @tap.stop @touchmove.stop><Cart ref="cartRef" embedded @close="closeCart" @changed="updateCart" /></view></view>
</template>

<script setup>
import Cart from "@/components/cocoflash/CartBody.vue"

import { ref, computed, watch } from 'vue'
import cookie from '@/utils/cookie'
import { call as buyerCall, token as buyerToken } from '@/pages-cocoflash/buyer-api'
import { addToCart, readCart } from '@/pages-cocoflash/cart-store'
import { MISSING, valuesFor, valueOf, matches, possible, initialChoices, selectedSku, matchesConfiguredFilters, categoryTabs, belongsToCategory, configuredFacets, availability, money, localApiOrigin, scopedToken, catalogImageUrl, registrationTextUrl, validRegistrationText, registrationMaterialUrl, registrationMaterialType, dimensionName, customerProduct } from './catalog-logic.mjs'

const props = defineProps({ apiBase: { type: String, default: '' } })
const products = ref([]), categorySettings = ref(null), loading = ref(true), error = ref(''), query = ref(''), category = ref({ key: 'all', label: '全部商品' })
const categoryError = ref(''), identity = ref('访客')
let identityGeneration = 0
async function refreshIdentity() {
  const attempt=++identityGeneration, access=buyerToken(); identity.value=access?'身份核对中':'访客'
  if (!access) return
  try { const buyer=await buyerCall('/member/cocoflash/buyer'); if(attempt!==identityGeneration)return;if(access!==buyerToken()){refreshOnShow();return}identity.value=({RETAIL:'消费者',STORE:'眼镜店',WHOLESALE:'批发商'})[buyer?.role] || '身份待核实' }
  catch { if(attempt!==identityGeneration)return; if(access!==buyerToken()){identity.value=buyerToken()?'身份待核实':'访客';products.value=[];closeProduct();updateCart();load()}else identity.value='身份待核实' }
}
const filters = ref({}), product = ref(null), choices = ref({}), quantity = ref(1), confirmation = ref('')
const cartCount = ref(0), cartTotal = ref(null)
let loadGeneration = 0, activeCatalogToken = null
function updateCart() {
  const lines=readCart().filter(x=>x.selected === true && !x.selectionReview)
  cartCount.value=lines.reduce((n,x)=>n+x.boxes,0)
  let total=0
  for(const line of lines){
    const sku=products.value.flatMap(p=>p.skus || []).find(s=>String(s.id)===String(line.skuId))
    if(!sku || !Number.isSafeInteger(sku.priceFen) || sku.priceFen<0){cartTotal.value=null;return}
    total+=sku.priceFen*line.boxes
    if(!Number.isSafeInteger(total)){cartTotal.value=null;return}
  }
  cartTotal.value=total
}
const registrationText = ref(''), registrationError = ref(''), registrationLoading = ref(false)
let registrationRequest = 0
const categories = computed(() => categoryTabs(products.value, categorySettings.value || []))
const baseProducts = computed(() => products.value.filter(p => belongsToCategory(p, category.value) && `${p.displayName || ''} ${p.category || ''}`.toLowerCase().includes(query.value.trim().toLowerCase())))
const visible = computed(() => baseProducts.value.filter(p => matchesConfiguredFilters(p, filters.value, categorySettings.value || [])))
const hasFilters = computed(() => Object.values(filters.value).some(v => v.length))
const filterDimensions = computed(() => categorySettings.value ? configuredFacets(baseProducts.value, categorySettings.value, category.value.key) : [])
watch(query, () => { filters.value = {} })
watch(categories, (items) => {
  const current = items.find(item => item.key === category.value.key)
  if (current) { category.value = current; return }
  category.value = items.find(item => item.label === category.value.label) || items[0]
  filters.value = {}
})
const sku = computed(() => product.value ? selectedSku(product.value, choices.value) : null)
const blocker = computed(() => availability(sku.value))
function displayValue(value, unit) { return value === MISSING ? '资料未提供' : value + (unit ? ' ' + unit : '') }
function stockText(s) { return !s ? '' : s.availableBoxes == null ? '库存待查' : s.availableBoxes <= 0 ? '缺货' : `可用库存 ${s.availableBoxes} 盒` }
function productStock(p) {
  const skus=p.skus || []
  if(!skus.length || skus.some(s=>s.availableBoxes == null)) return '库存待查'
  if(skus.every(s=>s.availableBoxes <= 0)) return '暂时缺货'
  const available=skus.filter(s=>s.availableBoxes > 0 && s.buyable === true).length
  return available === skus.length ? '有库存' : available > 0 ? '部分规格有库存' : '购买条件待核对'
}
function productPrice(p) {
  const amounts = (p.skus || []).map(s => s.priceFen).filter(v => Number.isInteger(v) && v >= 0)
  return amounts.length ? money(Math.min(...amounts)) + (new Set(amounts).size > 1 ? ' 起' : '') : '价格待确认'
}
function imageUrl(image) { return catalogImageUrl(props.apiBase, image) }
const cartOpen = ref(false), cartRef = ref(null)
function openCart() { cartOpen.value=true; uni.hideTabBar({animation:false,fail:()=>{}}) }
function closeCart() { cartOpen.value=false; uni.showTabBar({animation:false,fail:()=>{}}); updateCart() }
const storeOpen = ref(false), store = ref(null), storeLoading = ref(false), storeError = ref('')
let storeRequest = 0
function closeStore() {
  storeRequest++
  storeOpen.value = false
  store.value = null
}
async function openStore() {
  const request = ++storeRequest
  storeOpen.value = true
  storeLoading.value = true
  storeError.value = ''
  store.value = null
  try {
    const data = await buyerCall('/product/cocoflash/store-public', 'GET', undefined, false)
    if (request === storeRequest) store.value = data
  } catch {
    if (request === storeRequest) storeError.value = '门店资料暂不可查，请稍后重试。'
  } finally {
    if (request === storeRequest) storeLoading.value = false
  }
}
function viewStoreFile(id) {
  if (!storeOpen.value || !/^[0-9a-f]{32}$/.test(id || '') ||
      !store.value?.certificates?.some(item => item.fileId === id)) return
  const request = ++storeRequest
  const fail = () => {
    if (request === storeRequest) uni.showToast({ title: '证照暂不可查看', icon: 'none' })
  }
  uni.downloadFile({
    url: props.apiBase.replace(/\/$/, '') + '/product/cocoflash/store-public/file/' + id,
    success(result) {
      if (request !== storeRequest) return
      const type = registrationMaterialType(result)
      if (!type) return fail()
      if (type === 'application/pdf') uni.openDocument({ filePath: result.tempFilePath, fileType: 'pdf', fail })
      else uni.previewImage({ urls: [result.tempFilePath], fail })
    },
    fail
  })
}
function changeCategory(value) { category.value = value; filters.value = {} }
function toggleFilter(key, value) {
  const current = filters.value[key] || []
  filters.value = { ...filters.value, [key]: current.includes(value) ? current.filter(v => v !== value) : [...current, value] }
}
function resetRegistration() { registrationRequest++; registrationText.value = ''; registrationError.value = ''; registrationLoading.value = false }
function sameCatalogIdentity(){const current=scopedToken(props.apiBase,cookie.get('catalogTokenOrigin'),cookie.get('catalogAccessToken'));if(activeCatalogToken!==current){refreshOnShow();return false}return true}
function openProduct(p) { if(!sameCatalogIdentity())return;resetRegistration(); product.value = p; choices.value = initialChoices(p); quantity.value = 1 }
function closeProduct() { resetRegistration(); product.value = null }
function openRegistration() {
  resetRegistration()
  const registration = product.value?.registration
  const textUrl = registrationTextUrl(props.apiBase, registration)
  const materialUrl = registrationMaterialUrl(props.apiBase, registration)
  if (!textUrl && !materialUrl) { registrationError.value = '资料暂不可查看，请联系商家'; return }
  const requestId = registrationRequest
  registrationLoading.value = true
  const failed = () => { if (requestId === registrationRequest) registrationError.value = '资料读取失败，请稍后重试或联系商家' }
  if (textUrl) {
    uni.request({ url: textUrl, method: 'GET', dataType: 'text', responseType: 'text',
      success(response) {
        if (requestId !== registrationRequest) return
        if (validRegistrationText(response)) registrationText.value = response.data
        else failed()
      },
      fail: failed,
      complete() { if (requestId === registrationRequest) registrationLoading.value = false }
    })
    return
  }
  uni.downloadFile({ url: materialUrl,
    success(response) {
      if (requestId !== registrationRequest) return
      const type = registrationMaterialType(response)
      if (!type) { failed(); return }
      if (type === 'application/pdf') uni.openDocument({ filePath: response.tempFilePath, fileType: 'pdf', fail: failed })
      else uni.previewImage({ urls: [response.tempFilePath], fail: failed })
    },
    fail: failed,
    complete() { if (requestId === registrationRequest) registrationLoading.value = false }
  })
}

function choose(key, value) { if (possible(product.value, choices.value, key, value)) choices.value = { ...choices.value, [key]: value } }
function confirmSelection() {
  if (!sameCatalogIdentity()) return
  if (!sku.value || blocker.value || quantity.value > sku.value.availableBoxes) return
  const summary = (product.value.dimensions || []).map(d => `${dimensionName(d)} ${displayValue(valueOf(sku.value,d.key), d.unit)}`).join(' / ')
  try {
    addToCart({
      skuId: sku.value.id,
      productId: sku.value.originalProductId ?? product.value.id,
      displayName: product.value.displayName,
      values: sku.value.values,
      dimensions: product.value.dimensions,
      unitFen: sku.value.priceFen
    }, quantity.value)
  } catch (e) {
    confirmation.value = e.message
    uni.showToast({ title: e.message, icon: 'none' })
    return
  }
  confirmation.value = `已加入 ${product.value.displayName} ${summary}，${quantity.value} 盒`
  updateCart()
  closeProduct()
}
function categorySettingsFailed() { categorySettings.value = null; filters.value = {}; categoryError.value = '分类筛选暂不可用，商品仍可浏览，请重试' }
function load() {
  if (!localApiOrigin(props.apiBase)) { loading.value = false; error.value = '请配置本地商品服务地址'; return }
  const generation = ++loadGeneration
  products.value = []; updateCart(); loading.value = true; error.value = ''; categoryError.value = ''; categorySettings.value = null; filters.value = {}
  const token = scopedToken(props.apiBase, cookie.get('catalogTokenOrigin'), cookie.get('catalogAccessToken'))
  activeCatalogToken = token
  uni.request({ url: props.apiBase.replace(/\/$/, '') + '/product/cocoflash/catalog', method: 'GET', header: token ? { Authorization: 'Bearer ' + token } : {},
    success(response) {
      if (generation !== loadGeneration) return
      if (token !== scopedToken(props.apiBase, cookie.get('catalogTokenOrigin'), cookie.get('catalogAccessToken'))) { refreshOnShow(); return }
      const body = response.data
      if (response.statusCode !== 200 || !body || body.code !== 0 || !Array.isArray(body.data)) { error.value = (body && body.msg) || '商品加载失败'; products.value = []; return }
      products.value = body.data.map(customerProduct)
      updateCart()
      uni.request({
        url: props.apiBase.replace(/\/$/, '') + '/product/cocoflash/categories',
        method: 'GET',
        success(result) {
          if (generation !== loadGeneration) return
          if (token !== scopedToken(props.apiBase, cookie.get('catalogTokenOrigin'), cookie.get('catalogAccessToken'))) { refreshOnShow(); return }
          if (result.statusCode === 200 && result.data?.code === 0 && Array.isArray(result.data.data)) {
            categorySettings.value = result.data.data
            categoryError.value = ''
          } else { categorySettingsFailed() }
        },
        fail: () => { if (generation !== loadGeneration) return; if(token !== scopedToken(props.apiBase,cookie.get('catalogTokenOrigin'),cookie.get('catalogAccessToken'))){refreshOnShow();return}categorySettingsFailed() }
      })
    }, fail() { if (generation !== loadGeneration) return; if(token !== scopedToken(props.apiBase,cookie.get('catalogTokenOrigin'),cookie.get('catalogAccessToken'))){refreshOnShow();return}error.value = '商品加载失败，请检查网络'; products.value = [] }, complete() { if (generation === loadGeneration) loading.value = false } })
}
function refreshOnShow() {
  closeProduct()
  confirmation.value = ''
  refreshIdentity()
  updateCart()
  if(cartOpen.value) cartRef.value?.refresh()
  load()
}
defineExpose({ refreshOnShow, closeStore, closeCart, isCartOpen: () => cartOpen.value })
</script>

<style scoped>
.catalog {
  height: 100vh;
  /* #ifdef H5 */
  height: calc(100vh - var(--window-bottom, 50px));
  /* #endif */
  display: flex;
  flex-direction: column;
  background: #fff;
  color: #26322f;
}
.header {
  padding: calc(env(safe-area-inset-top) + 100rpx) 28rpx 20rpx;
  background: #f5f8f6;
}
.brand {
  font-size: 38rpx;
  font-weight: 700;
  color: #176a55;
  margin-bottom: 20rpx;
}
.brand-caption {
  font-size: 22rpx;
  font-weight: 400;
  margin-left: 10rpx;
}
.store-link {
  display: inline-block;
  margin-left: 14rpx;
  background: transparent;
  color: #176a55;
  font-size: 22rpx;
  line-height: 2;
}
.store-link::after {
  border: none;
}
.search {
  background: white;
  border: 1px solid #dce6e1;
  border-radius: 18rpx;
  height: 72rpx;
  padding: 0 20rpx;
  font-size: 26rpx;
}
.shop {
  display: flex;
  flex: 1;
  min-height: 0;
}
.shop.shop-hidden { display: none; }
.categories {
  width: 170rpx;
  height: 100%;
  background: #f4f7f5;
  flex-shrink: 0;
}
.category {
  width: 100%;
  margin: 0;
  border-radius: 0;
  background: transparent;
  font-size: 25rpx;
  padding: 22rpx 8rpx;
  line-height: 1.5;
  color: #54635d;
}
.category::after,.option::after,.filter-option::after,.clear::after,.close::after {
  border: none;
}
.category.active {
  background: #fff;
  color: #14745c;
  font-weight: bold;
  border-left: 6rpx solid #17745e;
}
.goods {
  flex: 1;
  height: 100%;
  min-width: 0;
}
.section-title {
  padding: 25rpx 22rpx 10rpx;
  font-size: 30rpx;
  font-weight: bold;
}
.filters {
  padding: 0 20rpx 10rpx;
}
.filter-line {
  margin: 12rpx 0;
}
.filter-name {
  font-size: 23rpx;
  color: #65746c;
  margin-right: 8rpx;
}
.filter-option,.option {
  display: inline-block;
  margin: 4rpx;
  background: #f4f7f5;
  color: #42564d;
  font-size: 22rpx;
  line-height: 2.2;
}
.filter-option.chosen,.option.chosen {
  background: #dff1e9;
  color: #0a7257;
}
.option.unavailable {
  color: #aab5af;
  background: #f3f3f3;
}
.clear {
  background: transparent;
  color: #17745e;
  font-size: 22rpx;
  padding: 0;
}
.item {
  display: flex;
  gap: 18rpx;
  margin: 0 20rpx;
  padding: 24rpx 0;
  border-bottom: 1px solid #eef1ef;
}
.image {
  width: 150rpx;
  height: 150rpx;
  flex-shrink: 0;
  border-radius: 12rpx;
}
.placeholder {
  display: flex;
  align-items: center;
  justify-content: center;
  background: #f0f4f1;
  color: #809087;
  font-size: 19rpx;
  text-align: center;
}
.item-body {
  flex: 1;
  min-width: 0;
}
.name,.modal-name {
  font-size: 28rpx;
  font-weight: 700;
}
.description {
  font-size: 22rpx;
  color: #849088;
  margin-top: 8rpx;
}
.item-bottom {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 16rpx;
}
.money {
  color: #bd5d3f;
  font-weight: bold;
  font-size: 26rpx;
}
.primary,.confirm {
  background: #176f59;
  color: white;
  font-size: 23rpx;
}
.primary {
  margin: 0;
  line-height: 2.4;
}
.category-warning { padding: 12rpx 28rpx; color: #875c28; font-size: 23rpx; }
.category-warning button { display: inline-block; margin-left: 12rpx; }
.state,.empty {
  padding: 40rpx;
  color: #78877f;
  font-size: 25rpx;
}
.bottom {
  border-top: 1px solid #e6eee9;
  padding: 20rpx 28rpx calc(20rpx + env(safe-area-inset-bottom));
  font-size: 23rpx;
  background: #fff;
}
.bottom-note {
  color: #8b9991;
}
.overlay {
  position: fixed;
  top: 0;
  right: 0;
  bottom: 0;
  left: 0;
  /* #ifdef H5 */
  /* The web tab bar includes the safe area. Native tabs sit outside the page. */
  bottom: var(--window-bottom, 50px);
  /* #endif */
  z-index: 99;
  background: rgba(18,31,25,.5);
  display: flex;
  align-items: flex-end;
}
.modal {
  width: 100%;
  max-height: 82%;
  display: flex;
  flex-direction: column;
  overflow: hidden;
  box-sizing: border-box;
  background: white;
  border-radius: 28rpx 28rpx 0 0;
  padding: 28rpx;
}
.modal-body {
  min-height: 0;
  overflow-y: auto;
  overflow-wrap: anywhere;
  overscroll-behavior: contain;
}
.modal-name {
  min-width: 0;
  max-height: 18vh;
  overflow-y: auto;
  overflow-wrap: anywhere;
}
.modal-head {
  flex: none;
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.close {
  flex: none;
  margin: 0;
  background: transparent;
  font-size: 42rpx;
  line-height: 1;
}
.registration {
  margin-top: 20rpx;
  padding: 18rpx;
  border-radius: 14rpx;
  background: #f1f8f5;
  color: #455b50;
  font-size: 23rpx;
  line-height: 1.6;
}
.registration-title { font-weight: bold; color: #26322f; }
.registration-button { display: inline-block; margin: 8rpx 0; color: #176750; background: transparent; padding: 0; font-size: 23rpx; }
.registration-button::after { border: none; }
.registration-error { color: #ad6048; }
.registration-content { white-space: pre-wrap; overflow-wrap: anywhere; padding-top: 10rpx; }
.dimension {
  margin-top: 24rpx;
}
.dimension-name {
  font-size: 24rpx;
  font-weight: bold;
  margin-bottom: 10rpx;
}
.fixed {
  color: #455b50;
  font-size: 24rpx;
}
.selection-info {
  display: flex;
  justify-content: space-between;
  margin-top: 20rpx;
  font-size: 23rpx;
  color: #65746c;
}
.blocker {
  color: #ad6048;
  font-size: 23rpx;
  margin-top: 12rpx;
}
.quantity {
  display: flex;
  align-items: center;
  gap: 20rpx;
  margin: 20rpx 0;
  font-size: 25rpx;
}
.quantity-button {
  margin: 0;
}
.confirm {
  flex: none;
  margin: 12rpx 0 0;
  min-height: 44px;
  line-height: 44px;
  width: 100%;
}
.confirm.blocked {
  background: #d2ddd7;
  color: #78877f;
}

.cart-notice{padding:8rpx 24rpx;font-size:22rpx;color:#626090;background:#f4f3fb}.stock{font-size:21rpx;color:#858a9f;margin-top:8rpx}.identity{font-size:22rpx;color:#7976ae;margin:-8rpx 0 14rpx}.catalog{background:#f8f8fc;color:#292b50}
.header{padding:calc(var(--status-bar-height) + 90rpx) 28rpx 20rpx;background:#fff}.brand{color:#292950}.brand-caption{color:#8688a7}.store-link,.clear{color:#6965b1}.search{border-color:#e5e5f2;background:#f8f8fc}.categories{background:#f2f2f9}.category{color:#777b91}.category.active{color:#5d59ac;border-left-color:#7772c6}.goods{background:#fff}.filter-option,.option{background:#f3f3fa;color:#626784}.filter-option.chosen,.option.chosen{background:#e9e8fa;color:#5650ab}.item{border-color:#f0f0f5}.money{color:#373465}.primary,.confirm{background:#55519f;color:white}.description,.state,.empty{color:#8b8da2}.bottom{display:flex;align-items:center;justify-content:space-between;gap:12rpx;border-color:#e9e9f3;padding:12rpx 24rpx;background:#fff;color:#555779}.bottom text{flex:1;min-width:0}.bottom button{margin:0}.overlay{background:rgba(24,25,51,.55)}.registration{background:#f5f5fb;color:#565a76}.registration-title{color:#292b50}.registration-button{color:#625eaf}.confirm.blocked{background:#dfdfeb;color:#8c8da0}
</style>

<style scoped>
.cart-shade{position:fixed;inset:0;z-index:999;background:rgba(24,25,51,.55);display:flex;align-items:flex-end}.cart-sheet{width:100%;max-height:82vh;overflow-y:auto;background:#faf9fd;border-radius:24px 24px 0 0;padding-bottom:env(safe-area-inset-bottom)}
</style>
