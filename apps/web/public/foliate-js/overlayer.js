const createSVGElement = tag =>
    document.createElementNS('http://www.w3.org/2000/svg', tag)

const mergeLineRects = (rects, vertical = false) => {
    const merged = []
    for (const rect of rects) {
        if (rect.width <= 0 || rect.height <= 0) continue
        const prev = merged[merged.length - 1]
        const sameLine = prev && (vertical
            ? Math.abs(prev.left - rect.left) <= 2
              && Math.abs((prev.left + prev.width) - (rect.left + rect.width)) <= 2
              && rect.top <= prev.top + prev.height + 2
              && rect.top + rect.height >= prev.top - 2
            : Math.abs(prev.top - rect.top) <= 2
              && Math.abs((prev.top + prev.height) - (rect.top + rect.height)) <= 2
              && rect.left <= prev.left + prev.width + 2
              && rect.left + rect.width >= prev.left - 2)
        if (sameLine) {
            const left = Math.min(prev.left, rect.left)
            const top = Math.min(prev.top, rect.top)
            const right = Math.max(prev.left + prev.width, rect.left + rect.width)
            const bottom = Math.max(prev.top + prev.height, rect.top + rect.height)
            merged[merged.length - 1] = { left, top, right, bottom, width: right - left, height: bottom - top }
        } else {
            merged.push({
                left: rect.left,
                top: rect.top,
                right: rect.left + rect.width,
                bottom: rect.top + rect.height,
                width: rect.width,
                height: rect.height,
            })
        }
    }
    return merged
}

let overlayerCounter = 0

export class Overlayer {
    #svg = createSVGElement('svg')
    #map = new Map()
    #doc = null
    #clipPath = null
    #clipPathPath = null
    #clipPathId
    #redrawFrame = null
    #highlightInk = []
    #highlightInkGroup = null
    #relativeInk

    constructor(doc, { relativeInk = false } = {}) {
        this.#doc = doc
        this.#relativeInk = relativeInk
        this.#clipPathId = `foliate-loupe-clip-${overlayerCounter++}`
        Object.assign(this.#svg.style, {
            position: 'absolute', top: '0', left: '0',
            width: '100%', height: '100%',
            pointerEvents: 'none',
        })

        // Create a clipPath to cut a hole for the loupe.
        // We use clip-rule="evenodd" with a large outer rect and inner circle
        // to create the hole effect efficiently without mask compositing.
        const defs = createSVGElement('defs')
        this.#clipPath = createSVGElement('clipPath')
        this.#clipPath.setAttribute('id', this.#clipPathId)
        this.#clipPath.setAttribute('clipPathUnits', 'userSpaceOnUse')

        this.#clipPathPath = createSVGElement('path')
        this.#clipPathPath.setAttribute('clip-rule', 'evenodd')
        this.#clipPathPath.setAttribute('fill-rule', 'evenodd') // for older renderers

        this.#clipPath.append(this.#clipPathPath)
        defs.append(this.#clipPath)
        this.#svg.append(defs)
}
    setHole(cx, cy, w, h, r) {
        // Define a path with a large outer rect and a capsule-shaped hole.
        // The capsule is a rounded rectangle (stadium shape) centred at (cx, cy).
        const outer = 'M -2000000 -2000000 H 4000000 V 4000000 H -2000000 Z'
        const hw = w / 2, hh = h / 2
        const cr = Math.min(r, hw, hh) // clamp corner radius
        const inner = `M ${cx - hw + cr} ${cy - hh}`
            + ` H ${cx + hw - cr}`
            + ` A ${cr} ${cr} 0 0 1 ${cx + hw} ${cy - hh + cr}`
            + ` V ${cy + hh - cr}`
            + ` A ${cr} ${cr} 0 0 1 ${cx + hw - cr} ${cy + hh}`
            + ` H ${cx - hw + cr}`
            + ` A ${cr} ${cr} 0 0 1 ${cx - hw} ${cy + hh - cr}`
            + ` V ${cy - hh + cr}`
            + ` A ${cr} ${cr} 0 0 1 ${cx - hw + cr} ${cy - hh} Z`
        this.#clipPathPath.setAttribute('d', `${outer} ${inner}`)

        this.#svg.setAttribute('clip-path', `url(#${this.#clipPathId})`)
        this.#svg.style.webkitClipPath = `url(#${this.#clipPathId})`
    }

    clearHole() {
        this.#svg.removeAttribute('clip-path')
        this.#svg.style.webkitClipPath = ''
        this.#clipPathPath.removeAttribute('d')
    }

    get element() {
        return this.#svg
    }
    get #zoom() {
        // Safari does not zoom the client rects, while Chrome, Edge and Firefox does
        if (/^((?!chrome|android).)*AppleWebKit/i.test(navigator.userAgent) && !window.chrome) {
            return window.getComputedStyle(this.#doc.body).zoom || 1.0
        }
        return 1.0
    }
    // Split a range into per-text-node sub-ranges (plus replaced elements
    // like images), so `getClientRects()` only ever returns line-level boxes.
    // Collecting rects on the whole range would also include the border boxes
    // of fully contained block elements, over-highlighting blank space.
    #splitRange(range) {
        const ancestor = range.commonAncestorContainer
        if (ancestor.nodeType !== Node.ELEMENT_NODE
            && ancestor.nodeType !== Node.DOCUMENT_NODE) return [range]
        const doc = ancestor.ownerDocument ?? ancestor
        const walker = doc.createTreeWalker(ancestor,
            NodeFilter.SHOW_TEXT | NodeFilter.SHOW_ELEMENT, {
                acceptNode: node => {
                    if (!range.intersectsNode(node)) return NodeFilter.FILTER_REJECT
                    if (node.nodeType === Node.TEXT_NODE) return NodeFilter.FILTER_ACCEPT
                    return node.matches?.('img, svg')
                        ? NodeFilter.FILTER_ACCEPT : NodeFilter.FILTER_SKIP
                },
            })
        const splitRanges = []
        for (let node = walker.nextNode(); node; node = walker.nextNode()) {
            const subRange = doc.createRange()
            if (node.nodeType === Node.TEXT_NODE) {
                subRange.selectNodeContents(node)
                if (subRange.compareBoundaryPoints(Range.START_TO_START, range) < 0) {
                    subRange.setStart(range.startContainer, range.startOffset)
                }
                if (subRange.compareBoundaryPoints(Range.END_TO_END, range) > 0) {
                    subRange.setEnd(range.endContainer, range.endOffset)
                }
            } else subRange.selectNode(node)
            splitRanges.push(subRange)
        }
        return splitRanges.length === 0 ? [range] : splitRanges
    }
    #getRects(range) {
        const zoom = this.#zoom
        const rects = []
        for (const subRange of this.#splitRange(range)) {
            for (const rect of subRange.getClientRects()) {
                rects.push({
                    left: rect.left * zoom,
                    top: rect.top * zoom,
                    right: rect.right * zoom,
                    bottom: rect.bottom * zoom,
                    width: rect.width * zoom,
                    height: rect.height * zoom,
                })
            }
        }
        return rects
    }
    #queueRedraw(attempt = 0) {
        if (this.#redrawFrame !== null) return
        const frameWindow = this.#doc.defaultView
        const raf = frameWindow?.requestAnimationFrame?.bind(frameWindow)
            ?? globalThis.requestAnimationFrame?.bind(globalThis)
        if (!raf) return
        this.#redrawFrame = raf(() => {
            this.#redrawFrame = null
            this.redraw()
            if (attempt < 2) this.#queueRedraw(attempt + 1)
        })
    }
    add(key, range, draw, options) {
        if (this.#map.has(key)) this.remove(key)
        if (typeof range === 'function') range = range(this.#svg.getRootNode())
        const rects = this.#getRects(range)
        const element = draw(rects, options)
        this.#svg.append(element)
        this.#map.set(key, { range, draw, options, element, rects })
        // CFI ranges can be resolved before the iframe's first paint. Their
        // initial client rects are then empty, so repaint across the next few
        // frames while the iframe finishes its layout.
        this.#queueRedraw()
    }
    remove(key) {
        if (!this.#map.has(key)) return
        this.#svg.removeChild(this.#map.get(key).element)
        this.#map.delete(key)
    }
    setHighlightInk(ranges) {
        this.#highlightInk = ranges
        this.#drawHighlightInk()
        if (ranges.length) this.#queueRedraw()
    }
    #drawHighlightInk() {
        this.#highlightInkGroup?.remove()
        this.#highlightInkGroup = null
        if (!this.#highlightInk.length) return
        const group = createSVGElement('g')
        const origin = this.#relativeInk ? this.#svg.getBoundingClientRect() : null
        const styles = new Map()
        for (const { range, style, color, opacity } of this.#highlightInk) {
            if (!range.startContainer.isConnected) continue
            const element = range.startContainer.parentElement
            let computed = styles.get(element)
            if (element && !computed) {
                computed = this.#doc.defaultView?.getComputedStyle(element)
                styles.set(element, computed)
            }
            let rects = this.#getRects(range)
            if (origin) rects = rects.map(rect => ({
                ...rect, left: rect.left - origin.left, right: rect.right - origin.left,
                top: rect.top - origin.top, bottom: rect.bottom - origin.top,
            }))
            group.append(Overlayer.ink(rects, {
                style, color: color ?? computed?.color ?? 'currentColor',
                writingMode: computed?.writingMode, opacity,
            }))
        }
        this.#svg.querySelector('defs').after(group)
        this.#highlightInkGroup = group
    }
    redraw() {
        this.#drawHighlightInk()
        for (const obj of this.#map.values()) {
            const { range, draw, options, element } = obj
            this.#svg.removeChild(element)
            const rects = this.#getRects(range)
            const el = draw(rects, options)
            this.#svg.append(el)
            obj.element = el
            obj.rects = rects
        }
    }
    hitTest({ x, y }, { tolerance = 5, filter } = {}) {
        const arr = Array.from(this.#map.entries())
        let closest = []
        let closestDistance = tolerance * tolerance
        for (let i = arr.length - 1; i >= 0; i--) {
            const [key, { range, rects }] = arr[i]
            if (filter && !filter(key)) continue
            for (const rect of rects) {
                if (rect.width <= 0 || rect.height <= 0) continue
                const dx = Math.max(rect.left - x, 0, x - rect.right)
                const dy = Math.max(rect.top - y, 0, y - rect.bottom)
                const distance = dx * dx + dy * dy
                if (distance === 0) return [key, range, rect]
                if (distance >= closestDistance) continue
                closest = [key, range, rect]
                closestDistance = distance
            }
        }
        return closest
    }
    hitTestAll({ x, y }, { tolerance = 5, filter } = {}) {
        const arr = Array.from(this.#map.entries())
        const maxDist = tolerance * tolerance
        const hits = []
        for (let i = arr.length - 1; i >= 0; i--) {
            const [key, { range, rects }] = arr[i]
            if (filter && !filter(key)) continue
            let bestRect = null
            let bestDist = Infinity
            for (const rect of rects) {
                if (rect.width <= 0 || rect.height <= 0) continue
                const dx = Math.max(rect.left - x, 0, x - rect.right)
                const dy = Math.max(rect.top - y, 0, y - rect.bottom)
                const distance = dx * dx + dy * dy
                if (distance < bestDist) {
                    bestDist = distance
                    bestRect = rect
                    if (distance === 0) break
                }
            }
            if (bestRect && bestDist <= maxDist) {
                hits.push({ key, range, rect: bestRect, distance: bestDist })
            }
        }
        return hits
    }
    static underline(rects, options = {}) {
        const { color = 'red', width: strokeWidth = 2, padding = 0, writingMode } = options
        const g = createSVGElement('g')
        g.setAttribute('fill', color)
        if (writingMode === 'vertical-rl' || writingMode === 'vertical-lr')
            for (const { right, top, height } of rects) {
                const el = createSVGElement('rect')
                el.setAttribute('x', right - strokeWidth / 2 + padding)
                el.setAttribute('y', top)
                el.setAttribute('height', height)
                el.setAttribute('width', strokeWidth)
                g.append(el)
            }
        else for (const { left, bottom, width } of rects) {
            const el = createSVGElement('rect')
            el.setAttribute('x', left)
            el.setAttribute('y', bottom - strokeWidth / 2 + padding)
            el.setAttribute('height', strokeWidth)
            el.setAttribute('width', width)
            g.append(el)
        }
        return g
    }
    static dashedUnderline(rects, options = {}) {
        const { color = 'red', width: strokeWidth = 1.5, padding = 0, writingMode } = options
        const g = createSVGElement('g')
        g.setAttribute('fill', 'none')
        g.setAttribute('stroke', color)
        g.setAttribute('stroke-width', strokeWidth)
        g.setAttribute('stroke-dasharray', '4 3')
        g.setAttribute('stroke-linecap', 'round')
        if (writingMode === 'vertical-rl' || writingMode === 'vertical-lr') {
            for (const { right, top, height } of rects) {
                const el = createSVGElement('line')
                el.setAttribute('x1', right - strokeWidth / 2 + padding)
                el.setAttribute('x2', right - strokeWidth / 2 + padding)
                el.setAttribute('y1', top)
                el.setAttribute('y2', top + height)
                g.append(el)
            }
        } else {
            for (const { left, bottom, width } of rects) {
                const el = createSVGElement('line')
                el.setAttribute('x1', left)
                el.setAttribute('x2', left + width)
                el.setAttribute('y1', bottom - strokeWidth / 2 + padding)
                el.setAttribute('y2', bottom - strokeWidth / 2 + padding)
                g.append(el)
            }
        }
        return g
    }
    static strikethrough(rects, options = {}) {
        const { color = 'red', width: strokeWidth = 2, writingMode } = options
        const g = createSVGElement('g')
        g.setAttribute('fill', color)
        if (writingMode === 'vertical-rl' || writingMode === 'vertical-lr')
            for (const { right, left, top, height } of rects) {
                const el = createSVGElement('rect')
                el.setAttribute('x', (right + left) / 2)
                el.setAttribute('y', top)
                el.setAttribute('height', height)
                el.setAttribute('width', strokeWidth)
                g.append(el)
            }
        else for (const { left, top, bottom, width } of rects) {
            const el = createSVGElement('rect')
            el.setAttribute('x', left)
            el.setAttribute('y', (top + bottom) / 2)
            el.setAttribute('height', strokeWidth)
            el.setAttribute('width', width)
            g.append(el)
        }
        return g
    }
    static squiggly(rects, options = {}) {
        const { color = 'red', width: strokeWidth = 2, padding = 0, writingMode } = options
        const g = createSVGElement('g')
        g.setAttribute('fill', 'none')
        g.setAttribute('stroke', color)
        g.setAttribute('stroke-width', strokeWidth)
        const block = strokeWidth * 1.5
        if (writingMode === 'vertical-rl' || writingMode === 'vertical-lr')
            for (const { right, top, height } of rects) {
                const el = createSVGElement('path')
                const n = Math.round(height / block / 1.5)
                const inline = height / n
                const ls = Array.from({ length: n },
                    (_, i) => `l${i % 2 ? -block : block} ${inline}`).join('')
                el.setAttribute('d', `M${right - strokeWidth / 2 + padding} ${top}${ls}`)
                g.append(el)
            }
        else for (const { left, bottom, width } of rects) {
            const el = createSVGElement('path')
            const n = Math.round(width / block / 1.5)
            const inline = width / n
            const ls = Array.from({ length: n },
                (_, i) => `l${inline} ${i % 2 ? block : -block}`).join('')
            el.setAttribute('d', `M${left} ${bottom + strokeWidth / 2 + padding}${ls}`)
            g.append(el)
        }
        return g
    }
    static ink(rects, options = {}) {
        const { color = 'red', style = 'underline', writingMode, opacity = 0.85, offset: extraOffset = 0, thicknessScale = 1 } = options
        const g = createSVGElement('g')
        g.setAttribute('fill', color)
        // Group-level opacity avoids double-darkening where adjacent ink segments meet.
        g.style.opacity = String(opacity)
        const vertical = writingMode === 'vertical-rl' || writingMode === 'vertical-lr'
        const fragments = style === 'dashed' ? rects.flatMap(rect => {
            const length = vertical ? rect.height : rect.width
            const size = vertical ? rect.width : rect.height
            const dash = Math.max(5, size * 0.32)
            const gap = Math.max(3, size * 0.18)
            const segments = []
            for (let offset = 0; offset < length; offset += dash + gap) {
                const extent = Math.min(dash, length - offset)
                if (extent < 1 && offset > 0) continue
                segments.push(vertical
                    ? { ...rect, top: rect.top + offset, height: extent }
                    : { ...rect, left: rect.left + offset, width: extent })
            }
            return segments
        }) : rects
        for (const rect of fragments) {
            const length = vertical ? rect.height : rect.width
            if (length <= 0) continue
            const fontSize = vertical ? rect.width : rect.height
            const thickness = Math.max(1.4, Math.min(2.8, fontSize * 0.065)) * thicknessScale
            const amplitude = style === 'squiggly' ? fontSize * 0.035 : fontSize * 0.003
            const wavelength = Math.max(12, fontSize * 0.75)
            const steps = Math.max(2, Math.ceil(length / 1.5))
            const upper = [], lower = []
            for (let i = 0; i <= steps; i++) {
                const distance = length * i / steps
                const taper = Math.min(1, distance / (thickness * 3), (length - distance) / (thickness * 3))
                const half = thickness / 2 * (0.35 + 0.65 * taper)
                    * (1 + 0.1 * Math.sin(distance / wavelength * 2.1))
                const center = Math.sin(distance / wavelength * Math.PI * 2) * amplitude
                // Keep ink anchored near the glyph descent edge so tight line-heights
                // do not push underlines into the next line's ascenders.
                const offset = (style === 'squiggly' ? amplitude * 0.5 : 0) + extraOffset
                const base = vertical
                    ? rect.right + offset
                    : (extraOffset > 0 ? rect.bottom + offset : rect.bottom - thickness * 0.25 + offset)
                upper.push(vertical
                    ? `${base + center - half},${rect.top + distance}`
                    : `${rect.left + distance},${base + center - half}`)
                lower.push(vertical
                    ? `${base + center + half},${rect.top + distance}`
                    : `${rect.left + distance},${base + center + half}`)
            }
            const el = createSVGElement('path')
            el.setAttribute('d', `M${upper.join(' L')} L${lower.reverse().join(' L')} Z`)
            g.append(el)
        }
        return g
    }
    static highlight(rects, options = {}) {
        const {
            color = 'red',
            opacity,
            fillOpacity,
            stroke,
            strokeWidth,
            strokeOpacity,
            padding = 0,
            radius = 4,
            radiusPadding = 2,
            vertical = false,
            pen = false,
            blendMode,
        } = options

        const g = createSVGElement('g')
        g.style.mixBlendMode = blendMode ?? 'var(--overlayer-highlight-blend-mode, normal)'

        // Use group-level opacity for fills so overlapping line rects at tight
        // line-heights composite as a single uniform layer instead of double-darkening.
        let fillTarget = g
        let strokeTarget = null
        if (stroke) {
            fillTarget = createSVGElement('g')
            fillTarget.setAttribute('fill', color)
            fillTarget.setAttribute('stroke', 'none')
            fillTarget.style.opacity = fillOpacity != null
                ? String(fillOpacity)
                : opacity != null
                    ? String(opacity)
                    : 'var(--overlayer-highlight-opacity, .3)'

            strokeTarget = createSVGElement('g')
            strokeTarget.setAttribute('fill', 'none')
            strokeTarget.setAttribute('stroke', stroke)
            strokeTarget.setAttribute('stroke-width', String(strokeWidth ?? 1.5))
            strokeTarget.setAttribute('stroke-linejoin', 'round')
            if (strokeOpacity != null) {
                strokeTarget.setAttribute('stroke-opacity', String(strokeOpacity))
            }
            g.append(fillTarget, strokeTarget)
        } else {
            g.setAttribute('fill', color)
            g.style.opacity = fillOpacity != null
                ? String(fillOpacity)
                : opacity != null
                    ? String(opacity)
                    : 'var(--overlayer-highlight-opacity, .3)'
        }

        const appendShape = (el) => {
            fillTarget.append(el)
            if (strokeTarget) strokeTarget.append(el.cloneNode(false))
        }

        const mergedRects = mergeLineRects(rects, vertical)
        for (const [index, { left, top, height, width }] of mergedRects.entries()) {
            if (pen && width > 0 && height > 0) {
                const el = createSVGElement('path')
                const length = vertical ? height : width
                const breadth = vertical ? width : height
                const inset = Math.min(1.5, breadth * 0.035)
                const tip = Math.min(2, length * 0.08)
                const points = []
                const steps = Math.max(1, Math.ceil(length / 24))
                for (let i = 0; i <= steps; i++) {
                    const along = length * i / steps
                    points.push([along, inset + Math.sin(i * 1.7) * 0.35])
                }
                for (let i = steps; i >= 0; i--) {
                    const along = Math.max(0, length * i / steps - tip)
                    points.push([along, breadth - inset + Math.sin(i * 1.3) * 0.35])
                }
                el.setAttribute('d', `M${points.map(([along, across]) => vertical
                    ? `${left + across},${top + along}`
                    : `${left + along},${top + across}`).join(' L')} Z`)
                appendShape(el)
                continue
            }
            const isFirst = index === 0
            const isLast = index === mergedRects.length - 1

            let x, y, w, h

            let radiusTopLeft, radiusTopRight, radiusBottomRight, radiusBottomLeft

            if (vertical) {
                x = left - padding
                y = top - padding - (isFirst ? radiusPadding : 0)
                w = width + padding * 2
                h = height + padding * 2 + (isFirst ? radiusPadding : 0) + (isLast ? radiusPadding : 0)
                radiusTopLeft = isFirst ? radius : 0
                radiusTopRight = isFirst ? radius : 0
                radiusBottomRight = isLast ? radius : 0
                radiusBottomLeft = isLast ? radius : 0
            } else {
                x = left - padding - (isFirst ? radiusPadding : 0)
                y = top - padding
                w = width + padding * 2 + (isFirst ? radiusPadding : 0) + (isLast ? radiusPadding : 0)
                h = height + padding * 2
                radiusTopLeft = isFirst ? radius : 0
                radiusTopRight = isLast ? radius : 0
                radiusBottomRight = isLast ? radius : 0
                radiusBottomLeft = isFirst ? radius : 0
            }

            const rtl = Math.min(radiusTopLeft, w / 2, h / 2)
            const rtr = Math.min(radiusTopRight, w / 2, h / 2)
            const rbr = Math.min(radiusBottomRight, w / 2, h / 2)
            const rbl = Math.min(radiusBottomLeft, w / 2, h / 2)

            if (rtl === 0 && rtr === 0 && rbr === 0 && rbl === 0) {
                const el = createSVGElement('rect')
                el.setAttribute('x', x)
                el.setAttribute('y', y)
                el.setAttribute('height', h)
                el.setAttribute('width', w)
                appendShape(el)
            } else {
                const el = createSVGElement('path')
                const d = `
                M ${x + rtl} ${y}
                L ${x + w - rtr} ${y}
                ${rtr > 0 ? `Q ${x + w} ${y} ${x + w} ${y + rtr}` : `L ${x + w} ${y}`}
                L ${x + w} ${y + h - rbr}
                ${rbr > 0 ? `Q ${x + w} ${y + h} ${x + w - rbr} ${y + h}` : `L ${x + w} ${y + h}`}
                L ${x + rbl} ${y + h}
                ${rbl > 0 ? `Q ${x} ${y + h} ${x} ${y + h - rbl}` : `L ${x} ${y + h}`}
                L ${x} ${y + rtl}
                ${rtl > 0 ? `Q ${x} ${y} ${x + rtl} ${y}` : `L ${x} ${y}`}
                Z
            `.trim().replace(/\s+/g, ' ')
                el.setAttribute('d', d)
                appendShape(el)
            }
        }
        return g
    }
    static outline(rects, options = {}) {
        const { color = 'red', width: strokeWidth = 3, padding = 0, radius = 3 } = options
        const g = createSVGElement('g')
        g.setAttribute('fill', 'none')
        g.setAttribute('stroke', color)
        g.setAttribute('stroke-width', strokeWidth)
        for (const { left, top, height, width } of rects) {
            const el = createSVGElement('rect')
            el.setAttribute('x', left - padding)
            el.setAttribute('y', top - padding)
            el.setAttribute('height', height + padding * 2)
            el.setAttribute('width', width + padding * 2)
            el.setAttribute('rx', radius)
            g.append(el)
        }
        return g
    }
    static bubble(rects, options = {}) {
        const { color = '#fbbf24', writingMode, opacity = 0.85, size = 20, padding = 10 } = options
        const isVertical = writingMode === 'vertical-rl' || writingMode === 'vertical-lr'
        const g = createSVGElement('g')
        g.style.opacity = opacity
        if (rects.length === 0) return g
        rects.splice(1)
        const firstRect = rects[0]
        const x = isVertical ? firstRect.right - size + padding : firstRect.right - size + padding
        const y = isVertical ? firstRect.bottom - size + padding : firstRect.top - size + padding
        firstRect.top = y - padding
        firstRect.right = x + size + padding
        firstRect.bottom = y + size + padding
        firstRect.left = x - padding
        const bubble = createSVGElement('path')
        const s = size
        const r = s * 0.15
        // Speech bubble shape with a small tail
        // Main rounded rectangle body
        const d = `
            M ${x + r} ${y}
            h ${s - 2 * r}
            a ${r} ${r} 0 0 1 ${r} ${r}
            v ${s * 0.65 - 2 * r}
            a ${r} ${r} 0 0 1 ${-r} ${r}
            h ${-s * 0.3}
            l ${-s * 0.15} ${s * 0.2}
            l ${s * 0.05} ${-s * 0.2}
            h ${-s * 0.6 + 2 * r}
            a ${r} ${r} 0 0 1 ${-r} ${-r}
            v ${-s * 0.65 + 2 * r}
            a ${r} ${r} 0 0 1 ${r} ${-r}
            z
        `.replace(/\s+/g, ' ').trim()

        bubble.setAttribute('d', d)
        bubble.setAttribute('fill', color)
        bubble.setAttribute('stroke', 'rgba(0, 0, 0, 0.2)')
        bubble.setAttribute('stroke-width', '1')
        // Add horizontal lines inside to represent text
        const lineGroup = createSVGElement('g')
        lineGroup.setAttribute('stroke', 'rgba(0, 0, 0, 0.3)')
        lineGroup.setAttribute('stroke-width', '1.5')
        lineGroup.setAttribute('stroke-linecap', 'round')
        const lineY1 = y + s * 0.18
        const lineY2 = y + s * 0.33
        const lineY3 = y + s * 0.48
        const lineX1 = x + s * 0.2
        const lineX2 = x + s * 0.8
        const line1 = createSVGElement('line')
        line1.setAttribute('x1', lineX1)
        line1.setAttribute('y1', lineY1)
        line1.setAttribute('x2', lineX2)
        line1.setAttribute('y2', lineY1)
        const line2 = createSVGElement('line')
        line2.setAttribute('x1', lineX1)
        line2.setAttribute('y1', lineY2)
        line2.setAttribute('x2', lineX2)
        line2.setAttribute('y2', lineY2)
        const line3 = createSVGElement('line')
        line3.setAttribute('x1', lineX1)
        line3.setAttribute('y1', lineY3)
        line3.setAttribute('x2', x + s * 0.6)
        line3.setAttribute('y2', lineY3)
        lineGroup.append(line1, line2, line3)

        if (isVertical) {
            const centerX = x + s / 2
            const centerY = y + s / 2
            bubble.setAttribute('transform', `rotate(90 ${centerX} ${centerY})`)
            lineGroup.setAttribute('transform', `rotate(90 ${centerX} ${centerY})`)
        }

        g.append(bubble)
        g.append(lineGroup)
        return g
    }
    // make an exact copy of an image in the overlay
    // one can then apply filters to the entire element, without affecting them;
    // it's a bit silly and probably better to just invert images twice
    // (though the color will be off in that case if you do heu-rotate)
    static copyImage([rect], options = {}) {
        const { src } = options
        const image = createSVGElement('image')
        const { left, top, height, width } = rect
        image.setAttribute('href', src)
        image.setAttribute('x', left)
        image.setAttribute('y', top)
        image.setAttribute('height', height)
        image.setAttribute('width', width)
        return image
    }
}
