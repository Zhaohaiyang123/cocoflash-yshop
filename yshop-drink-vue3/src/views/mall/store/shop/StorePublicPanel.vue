<template>
  <ContentWrap v-hasPermi="['store:shop:update']">
    <h2>门店公开资料</h2>
    <p>发布后，所有顾客可在选购页的“门店资质”看到这些资料。</p>
    <el-alert v-if="error" :title="error" type="error" :closable="false" />
    <el-form label-width="120px">
      <el-form-item label="经营主体"><el-input v-model="form.operator" maxlength="200" /></el-form-item>
      <el-form-item label="营业时间"><el-input v-model="form.hours" maxlength="300" /></el-form-item>
      <el-form-item label="联系与投诉方式"><el-input v-model="form.contact" maxlength="500" /></el-form-item>
      <div v-for="(item, index) in form.certificates" :key="index">
        <el-form-item label="证照名称"><el-input v-model="item.name" maxlength="200" /></el-form-item>
        <el-form-item label="证号"><el-input v-model="item.number" maxlength="200" /></el-form-item>
        <el-form-item label="证照文件">
          <input type="file" accept="image/png,image/jpeg,application/pdf" @change="upload($event, index)" />
          <span>{{ item.fileId ? '已上传' : '尚未上传' }}</span>
          <el-button v-if="item.fileId" @click="preview(item.fileId)">查看证照</el-button>
          <el-button @click="form.certificates.splice(index, 1)">删除此项</el-button>
        </el-form-item>
      </div>
      <el-button @click="form.certificates.push({name:'', number:'', fileId:''})">添加经营证照</el-button>
    </el-form>
    <p>
      <el-button :loading="busy" @click="change('SAVE')">保存草稿</el-button>
      <el-button type="primary" :loading="busy" @click="change('PUBLISH')">发布到门店资质</el-button>
      <el-button :loading="busy" @click="change('WITHDRAW')">撤下公开资料</el-button>
    </p>
    <p>{{ published ? '当前已有公开版本' : '当前没有公开版本' }}</p>
    <h3>发布记录</h3>
    <details v-for="entry in history" :key="entry.version">
      <summary>{{ entry.created_at }} · 员工 {{ entry.actor_id }} · {{ actions[entry.action] || entry.action }} · 版本 {{ entry.version }}</summary>
      <p v-if="historyDetails(entry)">经营主体：{{ historyDetails(entry).operator }}</p>
      <p v-if="historyDetails(entry)">营业时间：{{ historyDetails(entry).hours }}</p>
      <p v-if="historyDetails(entry)">联系与投诉：{{ historyDetails(entry).contact }}</p>
      <p v-for="certificate in historyDetails(entry)?.certificates || []" :key="certificate.fileId">
        {{ certificate.name }} · {{ certificate.number }}
        <el-button link @click="preview(certificate.fileId)">查看当时证照</el-button>
      </p>
    </details>
  </ContentWrap>
</template>
<script setup lang="ts">
import request from '@/config/axios'
import { ref, reactive, onMounted } from 'vue'
const root = '/product/cocoflash/store-public'
const version = ref(0)
const published = ref(false)
const busy = ref(false)
const error = ref('')
const history = ref<any[]>([])
const actions: Record<string, string> = { SAVE: '保存草稿', PUBLISH: '发布', WITHDRAW: '撤下' }
const form = reactive<{operator:string, hours:string, contact:string, certificates:{name:string,number:string,fileId:string}[]}>({operator:'', hours:'', contact:'', certificates:[]})
function historyDetails(entry: any) {
  try {
    const value = typeof entry.content_json === 'string' ? JSON.parse(entry.content_json) : entry.content_json
    return value?.draft || value?.published || null
  } catch { return null }
}
function apply(data: any) {
  version.value = data.version
  published.value = !!data.published
  const d = data.draft
  Object.assign(form, d || {operator:'', hours:'', contact:'', certificates:[]})
  form.certificates = (d?.certificates || []).map((x: any) => ({...x}))
}
async function load() {
  error.value = ''
  try {
    apply(await request.get({url:root}))
    history.value = await request.get({url:root + '/history'})
  } catch (e: any) { error.value = e?.msg || e?.message || '门店资料暂不可查' }
}
async function upload(event: Event, index: number) {
  const file = (event.target as HTMLInputElement).files?.[0]
  if (!file) return
  const selected = form.certificates[index]
  busy.value = true
  try {
    const data = new FormData()
    data.append('file', file)
    const response: any = await request.upload({url:root + '/file', data})
    if (form.certificates.includes(selected)) selected.fileId = response.data.id
  } catch (e: any) { error.value = e?.msg || e?.message || '证照上传失败' }
  finally { busy.value = false }
}
async function preview(id: string) {
  error.value = ''
  try {
    const blob: Blob = await request.download({url:root + '/file/' + encodeURIComponent(id)})
    const link = document.createElement('a')
    link.href = URL.createObjectURL(blob)
    link.target = '_blank'
    link.rel = 'noopener noreferrer'
    link.click()
    setTimeout(() => URL.revokeObjectURL(link.href), 60000)
  } catch (e: any) { error.value = e?.msg || e?.message || '证照暂不可查看' }
}
async function change(action: string) {
  if (action !== 'SAVE' && !window.confirm(action === 'PUBLISH' ? '将这些资料公开给所有顾客？' : '从选购页的“门店资质”撤下当前资料？')) return
  busy.value = true; error.value = ''
  try {
    apply(await request.put({url:root + '/' + action, data:{version:version.value, details:form}}))
    history.value = await request.get({url:root + '/history'})
  } catch (e: any) { error.value = e?.msg || e?.message || '保存失败，请刷新后重试' }
  finally { busy.value = false }
}
onMounted(load)
</script>
