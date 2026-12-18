import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { pathToFileURL } from 'node:url'
import vm from 'node:vm'

const root = resolve(process.argv[2] || '.', 'yshop-drink-uniapp-vue3')
const {localApiOrigin, scopedToken} = await import(pathToFileURL(resolve(root, 'components/cocoflash/catalog-logic.mjs')))
const load = filename => readFileSync(resolve(root, 'pages-cocoflash', filename), 'utf8')
const source = load('qualification.vue').match(/<script setup>([\s\S]*?)<\/script>/)[1]
const api = load('buyer-api.js')
const strip = code => code.replace(/^import .*$/gm, '').replace(/^export /gm, '')
const tick = () => new Promise(resolve => setImmediate(resolve))
const mine = '/member/cocoflash/application/mine'
const buyer = '/member/cocoflash/buyer'
const submitPath = '/member/cocoflash/application'
const base = 'http://127.0.0.1:0/app-api'
const stubRecord = (owner, version = 2, state = 'NEEDS') => ({businessName:'PLACEHOLDER-' + owner, version, role:'STORE', state, proofId:'FILE-' + owner})
const ok = (request, data) => request.success({statusCode:200, data:{code:0, data}})

function scenario(mutate = '') {
  const storage = new Map()
  const queues = {request:[], upload:[], download:[], sheet:[], image:[], pdf:[]}
  const opened = []
  const history = []
  const push = queue => arg => {queues[queue].push(arg); history.push([queue, arg.url, arg.header?.Authorization])}
  const uni = {
    getStorageSync: key => storage.get(key),
    removeStorageSync: key => storage.delete(key),
    request: push('request'), uploadFile: push('upload'), downloadFile: push('download'),
    showActionSheet: push('sheet'), chooseImage: push('image'),
    previewImage: arg => {opened.push(['image',arg.urls[0]]); arg.success()},
    openDocument: arg => {opened.push(['pdf',arg.filePath]); arg.success()},
    navigateBack: () => history.push(['back'])
  }
  const world = vm.createContext({
    uni, wx:{chooseMessageFile:push('pdf')}, catalogApiBase:base, localApiOrigin, scopedToken,
    ref:value => ({value}), computed: getter => ({get value(){return getter()}}),
    onShow: fn => {world.enter = fn}, onUnload: fn => {world.leave = fn}
  })
  function sign(owner) {
    storage.clear()
    if (!owner) return
    storage.set('catalogTokenOrigin', localApiOrigin(base))
    storage.set('catalogAccessToken', `FIXTURE-${owner}`)
    storage.set('catalogMemberId', owner)
  }
  sign('A')
  let combined = strip(api) + '\n' + strip(source)
    .replace(/\/\/ #ifndef MP-WEIXIN[\s\S]*?\/\/ #endif/g, '')
  const sets = {
    draftFence: [['(editing.value && (next?.version ?? 0)!==form.value.version) || ', '']],
    refreshFence: [['if(!valid(scope,gen) || request!==refreshGeneration) return; if(next', 'if(next']],
    cancelFence: [['busy.value=!!pending; form.value={}', 'busy.value=false; form.value={}'], ['|| busy.value || pending || uncertain)', '|| busy.value || uncertain)']],
    readinessFence: [['!editing.value || !canEdit.value || busy.value || uncertain)', '!editing.value || busy.value || uncertain)'], ['!scope || !ready.value || busy.value || uncertain || !record.value?.proofId','!scope || busy.value || uncertain || !record.value?.proofId']],
    uncertainFence: [['refreshGeneration++; uncertain={version:f.version}; ready.value=false; error.value', 'refreshGeneration++; error.value']]
  }
  const replacements = {
    late: ['refreshGeneration++; record.value=next; effective.value=null', 'record.value=next; effective.value=null'],
    expiry: ['if (res.statusCode === 401 || data.code === 401)', 'if (false)'],
    attachment: ['form.value.proofId=id;', 'void id;'],
    preview: ["if (token() !== access) return reject(new Error('登录状态已改变，请重试'))", 'if (false) return reject(new Error())']
  }
  if (mutate) {
    for (const [from,to] of sets[mutate] || [replacements[mutate]]) {
      assert.ok(combined.includes(from))
      combined = combined.replace(from,to)
    }
  }
  vm.runInContext(combined + '\nObject.assign(globalThis,{token,edit,cancel,chooseProof,submit,showProof,back,record,effective,editing,form,busy,error,canEdit})', world)
  function take(queue, path, owner) {
    const result = queues[queue].shift()
    assert.ok(result, `Missing ${queue} ${path || ''}`)
    if (path) assert.equal(result.url, base + path)
    if (owner) assert.equal(result.header.Authorization, 'Bearer FIXTURE-' + owner)
    return result
  }
  async function settle(entry, row, owner = 'A', state = row?.state || 'RETAIL') {
    ok(take('request',mine,owner),row)
    await tick()
    ok(take('request',buyer,owner),{state})
    await entry
  }
  async function ready(owner = 'A', row = stubRecord(owner)) {await settle(world.enter(),row,owner)}
  function chooser(kind = 'image') {
    world.chooseProof()
    take('sheet').success({tapIndex:kind === 'image' ? 0 : 1})
    return take(kind)
  }
  function file(picker, kind = 'image') {
    if (kind === 'image') picker.success({tempFilePaths:['PLACEHOLDER-IMAGE']})
    else picker.success({tempFiles:[{name:'placeholder.pdf',path:'PLACEHOLDER-PDF'}]})
  }
  function startUpload(kind = 'image') {
    file(chooser(kind),kind)
    return take('upload','/member/cocoflash/proof')
  }
  return {ui:world, sign, settle, ready, chooser, file, startUpload, take, queues, opened, history}
}
const tests = new Map()
const add = (label, fn) => tests.set(label, fn)

add('cancel during submit prevents another POST and recovers committed status', async () => {
  const c = scenario(process.env.DOCUMENT_MUTATION)
  await c.ready()
  c.ui.edit()
  const first = c.ui.submit()
  const request = c.take('request',submitPath,'A')
  assert.equal(request.data.version, 2)
  c.ui.cancel()
  assert.equal(c.ui.form.value.proofId, undefined)
  c.ui.edit()
  const second = c.ui.submit()
  const duplicate = c.queues.request.shift()
  if (duplicate) duplicate.success({statusCode:200,data:{code:409,msg:'SYNTHETIC STALE VERSION'}})
  await second
  ok(request,stubRecord('A',3,'PENDING'))
  await first
  console.log('RAW cancel-submit', JSON.stringify({second:duplicate?.method, version:c.ui.record.value?.version, state:c.ui.record.value?.state, editing:c.ui.editing.value}))
  assert.equal(duplicate, undefined)
  assert.equal(c.ui.record.value?.version,3)
})

add('superseded A refresh must not issue a B follow-up or expire B', async () => {
  const c = scenario(process.env.DOCUMENT_MUTATION)
  await c.ready()
  const old = c.ui.enter()
  const stalled = c.take('request', mine, 'A')
  c.sign('B')
  await c.ready('B')
  ok(stalled,stubRecord('A'))
  await tick()
  const unintended = c.queues.request.shift()
  if (unintended) unintended.success({statusCode:401})
  await old
  console.log('RAW stale continuation', JSON.stringify({authorization:unintended?.header.Authorization, remainingToken:c.ui.token() || null, proof:c.ui.record.value?.proofId || null}))
  assert.equal(unintended, undefined)
  assert.equal(c.ui.token(),'FIXTURE-B')
})

add('unavailable refresh blocks new chooser and preview but preserves draft', async () => {
  const c = scenario(process.env.DOCUMENT_MUTATION)
  await c.ready()
  c.ui.edit()
  const first = c.ui.enter()
  c.take('request',mine,'A').fail({})
  await first
  c.ui.chooseProof()
  const sheets = c.queues.sheet.length
  const draft = c.ui.form.value.proofId
  c.ui.cancel()
  const preview = c.ui.showProof()
  const requested = c.queues.request.shift()
  if (requested) requested.fail({})
  await preview
  console.log('RAW failed refresh actions', JSON.stringify({sheets,draft,preview:requested?.url}))
  assert.deepEqual([sheets, draft, !!requested],[0,'FILE-A',false])
})

async function proofReply(c, format, temporaryPath) {
  await tick()
  c.take('download','/member/cocoflash/proof/view?ticket=FIXTURE%2BPROOF','A').success({
    statusCode:200, header:{'Content-Type':format}, tempFilePath:temporaryPath
  })
}

add('picker then upload survive two independent same-account onShow cycles', async () => {
  const c = scenario(process.env.DOCUMENT_MUTATION)
  await c.ready()
  c.ui.edit()
  c.ui.form.value.businessName = 'PLACEHOLDER-DRAFT'
  const image = c.chooser()
  await c.ready()
  c.file(image)
  const upload = c.take('upload','/member/cocoflash/proof','A')
  const refresh = c.ui.enter()
  upload.success({statusCode:200,data:'{"code":0,"data":{"id":"FILE-UPDATED"}}'})
  await tick()
  await c.settle(refresh,stubRecord('A'))
  assert.deepEqual([c.ui.form.value.proofId,c.ui.form.value.businessName,c.ui.editing.value,c.ui.busy.value],
    ['FILE-UPDATED','PLACEHOLDER-DRAFT',true,false])
})

for (const [label,response] of [
  ['raw 401 without body',{statusCode:401}],
  ['raw 401 with JSON null',{statusCode:401,data:'null'}],
  ['HTTP 200 envelope code 401',{statusCode:200,data:'{"code":401}'}]
]) {
  add('upload expiry: '+label, async () => {
    const c = scenario(process.env.DOCUMENT_MUTATION)
    await c.ready()
    c.ui.edit()
    c.startUpload().success(response)
    await tick()
    assert.deepEqual([c.ui.token()||null,c.ui.editing.value,c.ui.record.value,c.ui.form.value.proofId,c.ui.busy.value,c.ui.canEdit.value],
      [null,false,null,undefined,false,false])
  })
}
for (const [label,response] of [
  ['raw 401 without body',{statusCode:401}],
  ['HTTP 200 envelope code 401',{statusCode:200,data:{code:401}}]
]) {
  add('ordinary expiry: '+label, async () => {
    const c = scenario()
    await c.ready()
    c.ui.edit()
    const refresh = c.ui.enter()
    c.take('request',mine,'A').success(response)
    await refresh
    assert.deepEqual([c.ui.token()||null,c.ui.editing.value,c.ui.record.value,c.ui.form.value.proofId,c.ui.canEdit.value],
      [null,false,null,undefined,false])
    c.ui.chooseProof()
    await c.ui.showProof()
    assert.equal(c.queues.sheet.length + c.queues.request.length,0)
  })
}
for (const [label, settle] of [
  ['transport failure', request => request.fail({})],
  ['HTTP 200 JSON null', request => request.success({statusCode:200,data:'null'})],
  ['HTTP 200 success without data', request => request.success({statusCode:200,data:{code:0}})],
  ['HTTP 200 success without id', request => request.success({statusCode:200,data:{code:0,data:{}}})]
]) {
  add('failed upload retains existing proof and permits valid retry: '+label, async () => {
    const c = scenario()
    await c.ready()
    c.ui.edit()
    settle(c.startUpload())
    await tick()
    assert.deepEqual([c.ui.form.value.proofId,c.ui.busy.value,c.ui.editing.value],['FILE-A',false,true])
    assert.match(c.ui.error.value,/重试/)
    c.startUpload('pdf').success({statusCode:200,data:{code:0,data:{id:'FILE-RETRY'}}})
    await tick()
    assert.deepEqual([c.ui.form.value.proofId,c.ui.busy.value,c.ui.error.value],['FILE-RETRY',false,''])
  })
}

add('late needs-supplement response never overwrites submitted version 3', async () => {
  const c = scenario(process.env.DOCUMENT_MUTATION)
  await c.ready()
  c.ui.edit()
  const posting = c.ui.submit()
  const post = c.take('request',submitPath,'A')
  assert.equal(post.method,'POST')
  assert.equal(post.data.version,2)
  await c.ui.submit()
  assert.equal(c.queues.request.length,0)
  const refreshing = c.ui.enter()
  const old = c.take('request',mine,'A')
  ok(post,stubRecord('A',3,'PENDING'))
  await posting
  ok(old,stubRecord('A'))
  await tick()
  if (c.queues.request.length) ok(c.take('request',buyer,'A'),{state:'NEEDS'})
  await refreshing
  assert.deepEqual([c.ui.record.value.version,c.ui.record.value.state,c.ui.canEdit.value,c.ui.busy.value],[3,'PENDING',false,false])
})

add('canceled picker and upload cannot overwrite later same-account draft', async () => {
  const c = scenario()
  await c.ready()
  c.ui.edit()
  const abandonedPicker = c.chooser()
  c.ui.cancel()
  c.ui.edit()
  c.file(abandonedPicker)
  assert.equal(c.queues.upload.length,0)
  const abandonedUpload = c.startUpload()
  c.ui.cancel()
  c.ui.edit()
  abandonedUpload.success({statusCode:200,data:{code:0,data:{id:'FILE-CANCELED'}}})
  await tick()
  assert.deepEqual([c.ui.form.value.proofId,c.ui.busy.value],['FILE-A',false])
  c.startUpload().success({statusCode:200,data:{code:0,data:{id:'FILE-NEW'}}})
  await tick()
  assert.equal(c.ui.form.value.proofId,'FILE-NEW')
})

add('switch during picker and upload clears A private form; stale expiry keeps B', async () => {
  const c = scenario()
  await c.ready()
  c.ui.edit()
  const picker = c.chooser()
  const upload = c.startUpload()
  c.sign('B')
  await c.ready('B')
  c.ui.edit()
  c.file(picker)
  upload.success({statusCode:401})
  await tick()
  assert.deepEqual([c.ui.token(),c.ui.form.value.proofId,c.ui.record.value.proofId,c.queues.upload.length,c.ui.busy.value],
    ['FIXTURE-B','FILE-B','FILE-B',0,false])
})

add('old preview download never opens and never clears B session', async () => {
  const c = scenario(process.env.DOCUMENT_MUTATION)
  await c.ready()
  const preview = c.ui.showProof()
  ok(c.take('request','/member/cocoflash/proof/FILE-A/ticket','A'),{ticket:'FIXTURE+PROOF'})
  await tick()
  const download = c.take('download','/member/cocoflash/proof/view?ticket=FIXTURE%2BPROOF','A')
  c.sign('B')
  await c.ready('B')
  download.success({statusCode:401})
  await preview
  assert.deepEqual([c.opened.length,c.ui.token(),c.ui.record.value?.proofId],[0,'FIXTURE-B','FILE-B'])
})

for (const [type,kind] of [['image/jpeg','image'],['application/pdf','pdf']]) {
  add('legitimate current-owner preview opens '+type, async () => {
    const c = scenario()
    await c.ready()
    const preview = c.ui.showProof()
    ok(c.take('request','/member/cocoflash/proof/FILE-A/ticket','A'),{ticket:'FIXTURE+PROOF'})
    await proofReply(c,type,'PLACEHOLDER-PRIVATE-TEMP')
    await preview
    assert.deepEqual(c.opened,[[kind,'PLACEHOLDER-PRIVATE-TEMP']])
  })
}

add('missing ticket prevents download and a valid retry opens proof', async () => {
  const c = scenario()
  await c.ready()
  const initial = c.ui.showProof()
  ok(c.take('request','/member/cocoflash/proof/FILE-A/ticket','A'),{})
  await initial
  assert.equal(c.queues.download.length,0)
  assert.match(c.ui.error.value,/凭证/)
  const retry = c.ui.showProof()
  ok(c.take('request','/member/cocoflash/proof/FILE-A/ticket','A'),{ticket:'FIXTURE+PROOF'})
  await proofReply(c,'image/jpeg','PLACEHOLDER-PRIVATE-TEMP')
  await retry
  assert.equal(c.opened.length,1)
})

add('unexpected JSON download performs one ordinary recheck and never opens', async () => {
  const c = scenario()
  await c.ready()
  const preview = c.ui.showProof()
  ok(c.take('request','/member/cocoflash/proof/FILE-A/ticket','A'),{ticket:'FIXTURE+PROOF'})
  await proofReply(c,'application/json','PLACEHOLDER-ERROR-TEMP')
  c.take('request',buyer,'A').success({statusCode:200,data:{code:401}})
  await preview
  assert.deepEqual([c.opened.length,c.ui.token()||null,c.ui.record.value,c.queues.request.length],[0,null,null,0])
})

add('signed-out member cannot edit or start document actions', async () => {
  const c = scenario()
  await c.ready()
  c.sign(null)
  await c.ui.enter()
  c.ui.edit()
  c.ui.chooseProof()
  await c.ui.submit()
  await c.ui.showProof()
  assert.deepEqual([c.ui.canEdit.value,c.ui.record.value,c.ui.editing.value,c.queues.request.length,c.queues.sheet.length],
    [false,null,false,0,0])
})

add('new application, pending, expired renewal and approved edit restriction', async () => {
  const c = scenario()
  await c.settle(c.ui.enter(),null,'A','NONE')
  assert.equal(c.ui.canEdit.value,true)
  c.ui.edit()
  c.startUpload().success({statusCode:200,data:{code:0,data:{id:'FILE-NEW'}}})
  await tick()
  const posting = c.ui.submit()
  const post = c.take('request',submitPath,'A')
  assert.deepEqual([post.data.version,post.data.proofId],[0,'FILE-NEW'])
  ok(post,stubRecord('A',1,'PENDING'))
  await posting
  assert.equal(c.ui.canEdit.value,false)
  await c.settle(c.ui.enter(),stubRecord('A',2,'APPROVED'),'A','APPROVED')
  assert.equal(c.ui.canEdit.value,false)
  await c.settle(c.ui.enter(),stubRecord('A',2,'APPROVED'),'A','EXPIRED')
  assert.equal(c.ui.canEdit.value,true)
  c.ui.edit()
  assert.deepEqual([c.ui.form.value.version,c.ui.form.value.proofId],[2,'FILE-A'])
})

add('raw 401 at proof ticket clears owner and emits no download', async () => {
  const c = scenario()
  await c.ready()
  const preview = c.ui.showProof()
  c.take('request','/member/cocoflash/proof/FILE-A/ticket','A').success({statusCode:401})
  await preview
  assert.deepEqual([c.ui.token()||null,c.ui.record.value,c.queues.download.length,c.opened.length],[null,null,0,0])
})

for (const [label,response] of [
  ['raw 401 without body',{statusCode:401}],
  ['HTTP 200 inline envelope code 401',{statusCode:200,data:'{"code":401}'}]
]) {
  add('preview expiry: '+label, async () => {
    const c = scenario()
    await c.ready()
    const preview = c.ui.showProof()
    ok(c.take('request','/member/cocoflash/proof/FILE-A/ticket','A'),{ticket:'FIXTURE+PROOF'})
    await tick()
    c.take('download','/member/cocoflash/proof/view?ticket=FIXTURE%2BPROOF','A').success(response)
    await preview
    assert.deepEqual([c.ui.token()||null,c.ui.record.value,c.opened.length],[null,null,0])
  })
}


add('lost response followed by newer needs-supplement must not reuse previous version', async () => {
  const c = scenario()
  await c.ready()
  c.ui.edit()
  const first = c.ui.submit()
  const sent = c.take('request',submitPath,'A')
  sent.fail({})
  await first
  assert.equal(c.ui.canEdit.value,false)
  await c.ui.submit()
  assert.equal(c.queues.request.length,0)
  // Simulate server v3 pending from the lost response and a subsequent staff review v4.
  await c.settle(c.ui.enter(),stubRecord('A',4,'NEEDS'))
  const retry = c.ui.submit()
  const replay = c.queues.request.shift()
  if (replay) replay.success({statusCode:200,data:{code:400,msg:'VERSION-MISMATCH'}})
  await retry
  console.log('RAW newer review',JSON.stringify({original:sent.data.version,observed:c.ui.record.value?.version,newPostVersion:replay?.data.version,retryEnabled:c.ui.canEdit.value,formVersion:c.ui.form.value.version}))
  assert.equal(replay,undefined)
})

add('lost response with unchanged authoritative version permits deliberate retry', async () => {
  const c = scenario(process.env.DOCUMENT_MUTATION)
  await c.ready()
  c.ui.edit()
  const first = c.ui.submit()
  c.take('request',submitPath,'A').fail({})
  await first
  assert.equal(c.ui.canEdit.value,false)
  await c.ui.submit()
  assert.equal(c.queues.request.length,0)
  const blockedRefresh = c.ui.enter()
  ok(c.take('request',mine,'A'),undefined)
  await blockedRefresh
  await c.ui.submit()
  assert.equal(c.queues.request.length,0)
  await c.settle(c.ui.enter(),stubRecord('A'))
  const retry = c.ui.submit()
  const post = c.take('request',submitPath,'A')
  assert.equal(post.data.version,2)
  ok(post,stubRecord('A',3,'PENDING'))
  await retry
  assert.deepEqual([c.ui.record.value.version,c.ui.editing.value],[3,false])
})

add('picker file returned while same-account refresh is pending remains usable', async () => {
  const c = scenario()
  await c.ready()
  c.ui.edit()
  const picker = c.chooser()
  const checking = c.ui.enter()
  c.file(picker)
  if (c.queues.upload.length) c.take('upload').success({statusCode:200,data:{code:0,data:{id:'FILE-CHOSEN'}}})
  await c.settle(checking,stubRecord('A'))
  await tick()
  if (c.queues.upload.length) c.take('upload').success({statusCode:200,data:{code:0,data:{id:'FILE-CHOSEN'}}})
  await tick()
  console.log('RAW picker overlap',JSON.stringify({proof:c.ui.form.value.proofId,actions:c.history.map(row=>row[0])}))
  assert.equal(c.ui.form.value.proofId,'FILE-CHOSEN')
})

add('action sheet callback cannot launch picker once same-account availability fails', async () => {
  const c = scenario()
  await c.ready()
  c.ui.edit()
  c.ui.chooseProof()
  const sheet = c.take('sheet')
  const reading = c.ui.enter()
  c.take('request',mine,'A').fail({})
  await reading
  sheet.success({tapIndex:0})
  console.log('RAW sheet after refresh failure',JSON.stringify({pickerCount:c.queues.image.length,canEdit:c.ui.canEdit.value}))
  assert.equal(c.queues.image.length,0)
})

add('a successful envelope without buyer state cannot unlock an uncertain application', async () => {
  const c = scenario()
  await c.ready()
  c.ui.edit()
  const first = c.ui.submit()
  c.take('request',submitPath,'A').fail({})
  await first
  const checking = c.ui.enter()
  ok(c.take('request',mine,'A'),stubRecord('A'))
  await tick()
  ok(c.take('request',buyer,'A'),{})
  await checking
  const pending = c.ui.submit()
  const requested = c.queues.request.shift()
  if (requested) requested.fail({})
  await pending
  console.log('RAW empty buyer state',JSON.stringify({requestVersion:requested?.data.version}))
  assert.equal(requested,undefined)
})

for (const [label,row] of [['newer',stubRecord('A',4,'NEEDS')],['missing',null]]) {
  add(`ordinary offline refresh invalidates ${label} draft`, async () => {
    const c = scenario(process.env.DOCUMENT_MUTATION); await c.ready(); c.ui.edit()
    const offline = c.ui.enter(); c.take('request',mine,'A').fail({}); await offline
    await c.settle(c.ui.enter(),row)
    await c.ui.submit()
    assert.equal(c.queues.request.length,0)
    assert.equal(c.ui.editing.value,false)
  })
}

let passed=0, failed=0
const selected = process.argv[3] || ''
console.log('Question: do the selected named scenarios preserve user ownership and avoid stale or repeated actions? Any emitted unexpected request, visible stale result, or lost earlier proof falsifies that scenario.')
for (const [label,fn] of tests) {
  if (selected && !label.includes(selected)) continue
  let deadline
  const timeout = new Promise((_, reject) => {deadline = setTimeout(() => reject(new Error('Synthetic request did not settle')), 500)})
  try {await Promise.race([fn(),timeout]); passed++; console.log('PASS',label)}
  catch (error) {failed++; console.log('FAIL',label,error.message)}
  finally {clearTimeout(deadline)}
}
console.log(`RESULT ${passed}/${passed+failed}`)
if (failed || passed + failed === 0) process.exitCode=1
