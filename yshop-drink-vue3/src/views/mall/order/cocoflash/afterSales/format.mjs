export const money = (v) => {
  if (!Number.isSafeInteger(v) || v < 0) return '待核实'
  const n = BigInt(v)
  return `¥${n / 100n}.${String(n % 100n).padStart(2, '0')}`
}
export const fen = (v) => {
  if (!/^(0|[1-9]\d*)(\.\d{1,2})?$/.test(v)) return null
  const [whole, fraction = ''] = v.split('.')
  const n = BigInt(whole) * 100n + BigInt(fraction.padEnd(2, '0'))
  return n <= BigInt(Number.MAX_SAFE_INTEGER) ? Number(n) : null
}
