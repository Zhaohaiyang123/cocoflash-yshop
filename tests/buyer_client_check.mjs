import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
const path = new URL('../yshop-drink-uniapp-vue3/pages-cocoflash/buyer-api.js', import.meta.url)
let source = await readFile(path, 'utf8')
source = source.replace("import { catalogApiBase } from '@/components/cocoflash/mode'", "const catalogApiBase = globalThis.testBase")
  .replace("import { localApiOrigin, scopedToken, isLocalApi } from '@/components/cocoflash/catalog-logic.mjs'", "import { localApiOrigin, scopedToken, isLocalApi } from '" + new URL('../yshop-drink-uniapp-vue3/components/cocoflash/catalog-logic.mjs', import.meta.url).href + "'")
const store = new Map(), calls = []
globalThis.testBase = 'http://127.0.0.1:48582/app-api'
globalThis.uni = { getStorageSync: k => store.get(k), setStorageSync: (k,v) => store.set(k,v), removeStorageSync: k => store.delete(k), request: o => { calls.push(o); if (o.url.endsWith('/expired')) return o.success({statusCode:401,data:{code:401}}); if (o.data?.password === 'bad') return o.success({statusCode:200,data:{code:400,msg:'登录失败'}}); o.success({statusCode:200,data:{code:0,data:o.url.endsWith('/login')?{userId:8,accessToken:'token-8'}:o.url.endsWith('/ticket')?{ticket:'test-ticket'}:{state:'PENDING'}}}) } }
const api = await import('data:text/javascript;base64,'+Buffer.from(source).toString('base64'))
await assert.rejects(api.call('/member/cocoflash/application/mine'), /请先登录/)
await assert.rejects(api.login('123','bad'), /登录失败/)
assert.equal(api.token(), '')
await api.login('123','good')
assert.equal(api.token(),'token-8')
assert.equal((await api.call('/member/cocoflash/application/mine')).state,'PENDING')
assert.equal(calls.at(-1).header.Authorization,'Bearer token-8')
await assert.rejects(api.call('/expired'), /登录已失效/)
assert.equal(api.token(),'')
await api.login('123','good')
let contentType = 'image/png', statusCode = 200, opened = ''
uni.downloadFile = o => o.success({ statusCode, header: { 'Content-Type': contentType }, tempFilePath: '/synthetic-file' })
uni.previewImage = o => { opened = 'image'; o.success() }
uni.openDocument = o => { opened = o.fileType; o.success() }
await api.viewProof('synthetic'); assert.equal(opened, 'image')
contentType = 'application/pdf'; await api.viewProof('synthetic'); assert.equal(opened, 'pdf')
contentType = 'text/html'; await assert.rejects(api.viewProof('synthetic'), /格式不支持/)
statusCode = 404; await assert.rejects(api.viewProof('synthetic'), /已过期/)
statusCode = 200; contentType = 'image/jpeg'; await api.viewProof('synthetic'); assert.equal(opened, 'image')
let delayed
const originalRequest=uni.request
uni.request=o=>{delayed=o}
const prior=api.call('/member/cocoflash/buyer')
store.set('catalogAccessToken','token-new-member');store.set('catalogMemberId',9)
delayed.success({statusCode:401,data:{code:401}})
await assert.rejects(prior,/登录已失效/)
assert.equal(api.token(),'token-new-member');assert.equal(store.get('catalogMemberId'),9)
uni.request=originalRequest
store.set('catalogTokenOrigin','http://localhost:48582')
assert.equal(api.token(),'')
await assert.rejects(api.call('/member/cocoflash/application/mine'), /请先登录/)
api.clearSession()
assert.equal(store.has('catalogAccessToken'),false)
assert.equal(store.has('catalogMemberId'),false)
console.log('PASS: signed-out, failed login, successful login, authenticated read, expired session, origin isolation, logout, image/PDF view, rejected MIME and HTTP, retry and late prior-account expiry (13 groups)')
