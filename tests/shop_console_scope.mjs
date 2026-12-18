import assert from 'node:assert/strict'
import { createRequestScope } from '../yshop-drink-vue3/src/views/mall/order/cocoflash/desk/scope.mjs'
const scope=createRequestScope()
const a=scope.begin(), b=scope.begin()
assert.equal(scope.owns(a), false, 'a superseded selection must lose ownership')
assert.equal(scope.owns(b), true, 'current selection must retain ownership')
scope.invalidate()
assert.equal(scope.owns(b), false, 'closing drawer must invalidate outstanding work')
const first=scope.begin(), repeated=scope.begin()
assert.equal(scope.owns(first), false, 'reopening the same number must create a fresh generation')
assert.equal(scope.owns(repeated), true)
let state='B', resolve
const delayed=new Promise(r=>{resolve=r}), prior=scope.begin()
const pending=delayed.then(value=>{if(scope.owns(prior))state=value})
scope.begin();resolve('A');await pending
assert.equal(state,'B','late audit must not replace current order data')
let error='', reject
const failing=new Promise((_,r)=>{reject=r}), old=scope.begin()
const failed=failing.catch(()=>{if(scope.owns(old))error='old error'})
scope.begin();reject(new Error('failure'));await failed
assert.equal(error,'','late failure must not set current order error')
const pages=createRequestScope(), trace=createRequestScope(), page1=pages.begin(), trace1=trace.begin(), page2=pages.begin()
assert.equal(pages.owns(page1),false,'older page response must lose ownership')
assert.equal(pages.owns(page2),true)
assert.equal(trace.owns(trace1),true,'independent queries must not invalidate each other')
console.log('staff request ownership controls passed')
