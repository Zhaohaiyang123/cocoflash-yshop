// The upstream payment symbols contain unused remote font declarations.
export function removeRemoteSvgFonts(code) {
  return code.replace(/@font-face\s*\{[^}]*font_1031158_1uhr8ri0pk5[^}]*\}/g, '')
}
