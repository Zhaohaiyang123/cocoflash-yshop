const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')
const { ref, computed } = require('vue')
const root = path.resolve(__dirname, '../yshop-drink-uniapp-vue3/pages-cocoflash')
function component(file, extra, result) {
  let script = fs.readFileSync(path.join(root, file), 'utf8').match(/<script setup>([\s\S]*?)<\/script>/)[1]
  script = script.replace(/^import .*$/gm, '').replace(/^onShow\(refresh\)$/m, '').replace(/^onMounted\(refresh\)$/m, '')
  return Function('ref', 'computed', 'onShow', 'onMounted', 'call', 'upload', 'viewProof', 'token', 'clearSession', 'login', script + '\nreturn {' + result + '}')(
    ref, computed, () => {}, () => {}, extra.call, async () => {}, async () => {}, () => 'synthetic', () => {}, async () => {})
}
let status = 'EXPIRED', state = 'APPROVED'
const api = { call: async path => path.endsWith('/buyer') ? { state: status, role: 'RETAIL' } : { state, role:'STORE', version:4, history:[] } }
;(async () => {
  const qualification = component('qualification.vue', api, 'refresh,stateLabel,canEdit,edit,editing')
  await qualification.refresh(); assert.equal(qualification.stateLabel.value, '已过期'); assert.equal(qualification.canEdit.value, true)
  qualification.edit(); assert.equal(qualification.editing.value, true)
  status = 'PENDING'; state = 'PENDING'; await qualification.refresh(); assert.equal(qualification.stateLabel.value, '审核中'); assert.equal(qualification.canEdit.value, false)
  status = 'SUSPENDED'; state = 'SUSPENDED'; await qualification.refresh(); assert.equal(qualification.stateLabel.value, '已暂停'); assert.equal(qualification.canEdit.value, false)
  status = 'APPROVED'; state = 'APPROVED'; await qualification.refresh(); assert.equal(qualification.stateLabel.value, '已通过'); assert.equal(qualification.canEdit.value, false)
  const account = component('account.vue', api, 'refresh,summary,action')
  status = 'EXPIRED'; await account.refresh(); assert.match(account.summary.value, /过期/); assert.equal(account.action.value, '申请续期')
  status = 'SUSPENDED'; await account.refresh(); assert.match(account.summary.value, /暂停/)
  console.log('PASS: real component setup with Vue refs: expired, renewal entry, pending, suspended and approved')
})().catch(e => { console.error(e); process.exitCode = 1 })
