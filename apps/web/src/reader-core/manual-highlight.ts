export function manualHighlightOptions(color: string, dark: boolean, writingMode?: string) {
  return {
    color,
    fillOpacity: dark ? 0.28 : 0.21,
    pen: true,
    blendMode: dark ? 'screen' : 'multiply',
    vertical: writingMode === 'vertical-rl' || writingMode === 'vertical-lr',
  }
}
