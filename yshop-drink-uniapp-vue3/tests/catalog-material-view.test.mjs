import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { registrationMaterialUrl, registrationMaterialType, registrationTextUrl, validRegistrationText } from '../components/cocoflash/catalog-logic.mjs'

const source = readFileSync(new URL('../components/cocoflash/Catalog.vue', import.meta.url), 'utf8')
const body = source.slice(source.indexOf('function openRegistration() {'), source.indexOf('\nfunction choose(', source.indexOf('function openRegistration() {')))
assert.ok(body.startsWith('function openRegistration() {') && body.includes('uni.downloadFile'))

function viewer(path) {
  const registration = { documentUrl: path }
  const product = { value: { registration } }
  const registrationText = { value: '' }, registrationError = { value: '' }, registrationLoading = { value: false }
  const props = { apiBase: 'http://127.0.0.1:48582/app-api' }
  let download, request, opened, image
  const uni = {
    downloadFile(options) { download = options },
    request(options) { request = options },
    openDocument(options) { opened = options },
    previewImage(options) { image = options }
  }
  const construct = new Function('product', 'props', 'registrationText', 'registrationError', 'registrationLoading',
    'uni', 'registrationMaterialUrl', 'registrationMaterialType', 'registrationTextUrl', 'validRegistrationText',
    `let registrationRequest=0;
    function resetRegistration(){ registrationRequest++; registrationText.value=''; registrationError.value=''; registrationLoading.value=false }
    ${body}
    return { openRegistration, resetRegistration }`)
  const actions = construct(product, props, registrationText, registrationError, registrationLoading, uni,
    registrationMaterialUrl, registrationMaterialType, registrationTextUrl, validRegistrationText)
  return { ...actions, registrationText, registrationError, get download() { return download }, get request() { return request },
    get opened() { return opened }, get image() { return image } }
}

test('customer opens local public image and PDF', () => {
  const path = '/app-api/product/cocoflash/material/' + 'a'.repeat(32)
  const image = viewer(path)
  image.openRegistration()
  assert.equal(image.download.url, 'http://127.0.0.1:48582' + path)
  image.download.success({statusCode:200,tempFilePath:'local-picture',header:{'Content-Type':'image/png'}})
  assert.deepEqual(image.image.urls,['local-picture'])
  const pdf = viewer(path)
  pdf.openRegistration()
  pdf.download.success({statusCode:200,tempFilePath:'local-pdf',header:{'content-type':'application/pdf'}})
  assert.equal(pdf.opened.filePath,'local-pdf')
  assert.equal(pdf.opened.fileType,'pdf')
  assert.equal(pdf.registrationError.value,'')
})

test('failures, unsafe paths and a closed view cannot open material', () => {
  const path = '/app-api/product/cocoflash/material/' + 'b'.repeat(32)
  const v = viewer(path)
  v.openRegistration()
  v.download.success({statusCode:200,tempFilePath:'local',header:{'content-type':'text/html'}})
  assert.ok(v.registrationError.value)
  v.openRegistration()
  v.download.fail()
  assert.ok(v.registrationError.value)
  v.openRegistration()
  const pending = v.download
  v.resetRegistration()
  pending.success({statusCode:200,tempFilePath:'late',header:{'content-type':'application/pdf'}})
  assert.equal(v.opened,undefined)
  const unsafe = viewer('http://elsewhere.invalid' + path)
  unsafe.openRegistration()
  assert.equal(unsafe.download,undefined)
  assert.ok(unsafe.registrationError.value)
})

test('existing synthetic plain text remains available', () => {
  const v = viewer('/app-api/product/cocoflash/demo-document')
  v.openRegistration()
  v.request.success({statusCode:200,data:'本地演示资料',header:{'content-type':'text/plain;charset=utf-8'}})
  assert.equal(v.registrationText.value,'本地演示资料')
})
