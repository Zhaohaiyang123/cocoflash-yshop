export function parseMoney(value) {
  const input = value.trim()
  if (!input) return null
  if (!/^\d+(?:\.\d{1,2})?$/.test(input))
    throw new Error('请输入大于零、最多两位小数的价格，或留空表示未设置')
  const [whole, decimals = ''] = input.split('.')
  const fen = BigInt(whole) * 100n + BigInt(decimals.padEnd(2, '0'))
  if (fen <= 0n || fen > 2147483647n) throw new Error('价格必须大于零且在允许范围内')
  return Number(fen)
}
