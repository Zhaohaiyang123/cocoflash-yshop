import assert from 'node:assert/strict'
import fs from 'node:fs'
import { removeRemoteSvgFonts } from '../yshop-drink-vue3/build/vite/cocoSvg.mjs'
const svg = fs.readFileSync('yshop-drink-vue3/src/assets/svgs/pay/icon/alipay_bar.svg', 'utf8')
assert(svg.includes('font_1031158_1uhr8ri0pk5'), 'fixture must include remote font')
const cleaned = removeRemoteSvgFonts(svg)
assert(!cleaned.includes('font_1031158_1uhr8ri0pk5'), 'remote font declaration must be removed')
assert(cleaned.includes('<path'), 'symbol drawing must survive')
assert.equal(removeRemoteSvgFonts('<style>@font-face{font-family:other;src:url(local.woff)}</style>'), '<style>@font-face{font-family:other;src:url(local.woff)}</style>')
console.log('shop console asset controls passed')
