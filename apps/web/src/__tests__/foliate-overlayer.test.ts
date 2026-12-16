import { describe, expect, it, vi } from 'vitest'

// @ts-expect-error plain vendored ESM without type declarations
import { Overlayer } from '../../public/foliate-js/overlayer.js'

const rects = [
  { left: 10, top: 20, right: 110, bottom: 40, width: 100, height: 20 },
  { left: 10, top: 45, right: 90, bottom: 65, width: 80, height: 20 },
]

describe('foliate overlayer compatibility', () => {
  it('uses group-level opacity so overlapping marker lines do not double-darken', () => {
    const group = Overlayer.highlight(rects, { color: '#eab308', fillOpacity: 0.21, pen: true, blendMode: 'multiply' })
    expect(group.getAttribute('fill')).toBe('#eab308')
    expect(group.getAttribute('fill-opacity')).toBeNull()
    expect(group.style.opacity).toBe('0.21')
    expect(group.style.mixBlendMode).toBe('multiply')
    expect(group.childElementCount).toBe(2)
  })

  it('keeps short, multi-line and vertical ink finite and deterministic', () => {
    const fragments = [...rects, { left: 0, top: 0, right: 0.5, bottom: 20, width: 0.5, height: 20 }]
    for (const writingMode of ['horizontal-tb', 'vertical-rl', 'vertical-lr']) {
      for (const style of ['underline', 'squiggly', 'dashed']) {
        const group = Overlayer.ink(fragments, { style, writingMode })
        if (style === 'dashed') expect(group.childElementCount).toBeGreaterThan(3)
        else expect(group.childElementCount).toBe(3)
        expect(group.innerHTML).not.toMatch(/NaN|Infinity/)
        expect(group.innerHTML).toBe(Overlayer.ink(fragments, { style, writingMode }).innerHTML)
        expect(group.innerHTML).not.toBe(Overlayer.ink(fragments, { style: style === 'underline' ? 'squiggly' : 'underline', writingMode }).innerHTML)
      }
    }
  })

  it('keeps rounded multi-line highlights from the overlayer baseline', () => {
    const group = Overlayer.highlight(rects)

    expect(group.childElementCount).toBe(2)
    expect(group.firstElementChild?.tagName.toLowerCase()).toBe('path')
    expect(group.style.opacity).toBe('var(--overlayer-highlight-opacity, .3)')
  })

  it('merges contiguous inline rects on the same line and separates fill opacity from stroke', () => {
    const inlineSplitRects = [
      { left: 10, top: 20, right: 60, bottom: 40, width: 50, height: 20 },
      { left: 60, top: 20, right: 90, bottom: 40, width: 30, height: 20 },
      { left: 90, top: 20, right: 150, bottom: 40, width: 60, height: 20 },
      { left: 10, top: 45, right: 80, bottom: 65, width: 70, height: 20 },
    ]
    const group = Overlayer.highlight(inlineSplitRects, { color: '#f59e0b', fillOpacity: 0.32, stroke: '#d97706', strokeOpacity: 0.85 })

    expect(group.childElementCount).toBe(2)
    const [fillGroup, strokeGroup] = Array.from(group.children) as SVGGElement[]
    expect(fillGroup.style.opacity).toBe('0.32')
    expect(fillGroup.childElementCount).toBe(2)
    expect(strokeGroup.getAttribute('stroke')).toBe('#d97706')
    expect(strokeGroup.getAttribute('stroke-opacity')).toBe('0.85')
    expect(strokeGroup.childElementCount).toBe(2)
  })

  it('preserves Bookdock idea annotations as dashed underlines', () => {
    const group = Overlayer.dashedUnderline(rects, { color: 'purple' })

    expect(group.getAttribute('stroke')).toBe('purple')
    expect(group.getAttribute('stroke-dasharray')).toBe('4 3')
    expect(group.childElementCount).toBe(2)
  })

  it('draws automatic lines with the same ink as notes without adding hit targets', () => {
    const text = document.createTextNode('annotation')
    document.body.append(text)
    const range = document.createRange()
    range.selectNodeContents(text)
    Object.defineProperty(range, 'getClientRects', { value: () => rects })
    const options = { style: 'dashed', color: '#b45309', opacity: 0.68 }
    const overlayer = new Overlayer(document)
    overlayer.setHighlightInk([{ range, ...options }])
    expect(overlayer.element.querySelector('g g')?.outerHTML).toBe(Overlayer.ink(rects, options).outerHTML)
    expect(overlayer.hitTest({ x: 20, y: 30 })).toEqual([])
    overlayer.add('note', range, Overlayer.ink, options)
    overlayer.redraw()
    expect(overlayer.hitTest({ x: 20, y: 30 })[0]).toBe('note')
    overlayer.setHighlightInk([])
    expect(overlayer.element.querySelector('g g')).toBeNull()
    expect(overlayer.hitTest({ x: 20, y: 30 })[0]).toBe('note')
    text.remove()
  })

  it('repaints ranges after the iframe first paint', () => {
    const text = document.createTextNode('annotation')
    document.body.append(text)
    const range = document.createRange()
    range.setStart(text, 0)
    range.setEnd(text, text.length)

    let width = 0
    Object.defineProperty(range, 'getClientRects', {
      configurable: true,
      value: () => [{ left: 10, top: 20, right: 10 + width, bottom: 40, width, height: 20 }],
    })
    let frame: FrameRequestCallback | undefined
    const requestAnimationFrame = vi.spyOn(window, 'requestAnimationFrame')
      .mockImplementation(callback => {
        frame = callback
        return 1
      })
    const overlayer = new Overlayer(document)

    overlayer.add('annotation', range, Overlayer.underline)
    expect(overlayer.element.querySelector('rect')?.getAttribute('width')).toBe('0')

    width = 100
    frame?.(16)
    expect(overlayer.element.querySelector('rect')?.getAttribute('width')).toBe('100')

    requestAnimationFrame.mockRestore()
    text.remove()
  })
})
