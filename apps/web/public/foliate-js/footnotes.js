const getTokens = value => new Set((value ?? '').split(/\s+/).filter(Boolean))
const getTypes = el => getTokens(el?.getAttributeNS?.('http://www.idpf.org/2007/ops', 'type')
    || el?.getAttribute?.('epub:type'))
const getRoles = el => getTokens(el?.getAttribute?.('role'))

const isSuper = el => {
    if (!el) return false
    try {
        const { verticalAlign } = getComputedStyle(el)
        return el.matches('sup') || verticalAlign === 'super'
            || verticalAlign === 'top' || verticalAlign === 'text-top'
            || /^\d/.test(verticalAlign)
    } catch {
        return false
    }
}

const refTypes = ['biblioref', 'glossref', 'noteref']
const refRoles = ['doc-biblioref', 'doc-glossref', 'doc-noteref']
const knownClasses = new Set(['duokan-footnote', 'footnote-link', 'footnote-ref', 'footnote'])
const isBacklink = el => getTypes(el).has('backlink') || getRoles(el).has('doc-backlink')
    || el?.matches?.('.backlink, .footnote-backref, .reversefootnote')
    || !isExplicitReference(el) && /^(?:[↩↑←⏎]|戻る|もどる|back|return)$/i.test(el?.textContent?.trim() ?? '')
const isExplicitReference = el => {
    const types = getTypes(el)
    const roles = getRoles(el)
    return refRoles.some(r => roles.has(r)) || refTypes.some(t => types.has(t))
        || [...(el?.classList ?? [])].some(name => knownClasses.has(name))
}

const isSuperscriptCandidate = el => !isBacklink(el)
    && (isSuper(el) || el?.children?.length === 1 && isSuper(el.children[0])
    || isSuper(el?.parentElement))

const getReferencedType = el => {
    const types = getTypes(el)
    const roles = getRoles(el)
    return roles.has('doc-biblioentry') || types.has('biblioentry') ? 'biblioentry'
        : roles.has('definition') || types.has('glossdef') ? 'definition'
        : roles.has('doc-endnote') || types.has('endnote') || types.has('rearnote') ? 'endnote'
        : roles.has('doc-footnote') || types.has('footnote') ? 'footnote'
        : roles.has('note') || types.has('note') ? 'note' : null
}

const isInline = 'a, span, sup, sub, em, strong, i, b, small, big'
const elementOf = value => {
    if (value?.nodeType === 1) return value
    if (value?.startContainer) return value.startContainer.nodeType === 1
        ? value.startContainer : value.startContainer.parentElement
    return null
}
const isNumberLink = el => /^\d{1,4}[.)]?$/.test(el?.textContent?.trim() ?? '')
const isNumberLinkCluster = anchor => {
    if (!isNumberLink(anchor)) return false
    let parent = anchor?.parentElement
    for (let depth = 0; parent && depth < 3; depth++, parent = parent.parentElement) {
        const links = [...parent.querySelectorAll('a[href]')]
        if (links.filter(isNumberLink).length >= 2) return true
    }
    return false
}
const noteBlockSelector = ':is(p, li, div, aside, section).note, .footnote, .endnote, .epubtype-footnote, .duokan-footnote-item'
const markerText = /^(?:[[({【〔〈〖]?(?:[a-z]{0,2}|[注註])\d{1,4}[\])}】〕〉〗.、]?|[*※†‡]\d{0,4})$/i
const isMarkerLink = el => {
    const text = el?.textContent?.trim().normalize('NFKC').replace(/\s+/g, '') ?? ''
    return markerText.test(text)
}
const findNoteBlock = target => {
    for (let el = target, depth = 0; el && depth <= 4 && !el.matches('body, html'); el = el.parentElement, depth++) {
        if (getReferencedType(el) || (!el.matches(isInline) && el.matches(noteBlockSelector))) return el
    }
    return null
}

export const getDuokanInlineNote = anchor => anchor?.matches?.('a.duokan-footnote:not([href])')
    ? anchor.querySelector('img[alt]')?.getAttribute('alt')?.trim() || ''
    : ''

export const classifyFootnoteReference = (anchor, target, hasReturnLink = false) => {
    if (!anchor?.getAttribute?.('href') || isBacklink(anchor)) return { kind: 'normal' }
    if (isExplicitReference(anchor)) {
        const types = getTypes(anchor)
        const roles = getRoles(anchor)
        const reason = refRoles.some(r => roles.has(r)) ? 'aria-role'
            : refTypes.some(t => types.has(t)) ? 'epub-type' : 'known-class'
        return { kind: 'explicit', reason }
    }
    const targetElement = elementOf(target)
    if (!targetElement) return { kind: 'normal' }
    const noteBlock = findNoteBlock(targetElement)
    const superscript = isSuperscriptCandidate(anchor) && !isNumberLinkCluster(anchor)
    if ((isMarkerLink(anchor) || superscript) && (getReferencedType(noteBlock) || hasReturnLink))
        return { kind: 'heuristic', reason: hasReturnLink ? 'verified-return-link' : 'declared-note-target' }
    if (superscript && (noteBlock || /^(?:fn|footnote|endnote|note)[-_.:]?\d/i.test(targetElement.id)))
        return { kind: 'heuristic', reason: 'superscript-note-target' }
    return { kind: 'normal' }
}

const isReturnLink = (book, href, sectionIndex, reference) => {
    if (!href?.includes('#') || !reference || !Number.isInteger(sectionIndex)) return false
    const resolved = book.resolveHref(href)
    if (resolved?.index !== sectionIndex) return false
    const target = resolved.anchor(reference.ownerDocument)
    if (!target) return false
    if (target === reference) return true
    // Calibre often puts the return anchor immediately before the reference.
    let previous = reference.previousSibling
    while (previous?.nodeType === 8 || previous?.nodeType === 3 && !previous.textContent.trim())
        previous = previous.previousSibling
    return target === previous && previous.matches?.('a[id]:not([href]), a[name]:not([href])')
        && !previous.textContent.trim()
}

const extractFootnote = (doc, anchor) => {
    const rawTarget = anchor(doc)
    const target = elementOf(rawTarget)
    let el = target
    if (!el) throw new Error('Failed to resolve footnote target')
    const noteBlock = findNoteBlock(el)
    if (noteBlock) return noteBlock
    while (el.matches(isInline)) {
        const parent = el.parentElement
        if (!parent) break
        el = parent
    }
    if (el === doc.body) {
        const sibling = target.nextElementSibling
        if (sibling && !sibling.matches(isInline)) return sibling
        throw new Error('Failed to extract footnote')
    }
    return el
}

export class FootnoteHandler extends EventTarget {
    detectFootnotes = true
    #nextRequestId = 0
    #pending = new Map()
    #cancelled = new Set()
    isReturnLink(book, href, index, reference) {
        try { return isReturnLink(book, href, index, reference) }
        catch { return false }
    }
    #showFragment(book, { index, anchor, singleBlock }, href, requestId, mount) {
        const view = document.createElement('foliate-view')
        return new Promise((resolve, reject) => {
            if (this.#cancelled.delete(requestId)) {
                view.remove()
                resolve({ kind: 'cancelled', view })
                return
            }
            let settled = false
            const cleanup = () => {
                this.#pending.delete(requestId)
                view.removeEventListener('load', onLoad)
            }
            const cancel = () => {
                if (settled) return
                settled = true
                cleanup()
                try { view.close() } catch { /* partial init */ }
                view.remove()
                resolve({ kind: 'cancelled', view })
            }
            this.#pending.set(requestId, { view, cancel })
            const onLoad = e => {
                if (settled) return
                try {
                    const { doc } = e.detail
                    const raw = anchor(doc)
                    const el = raw?.startContainer ? elementOf(raw) : extractFootnote(doc, () => raw)
                    if (!el || el === doc.body || el === doc.documentElement) throw new Error('Failed to resolve footnote target')
                    const type = getReferencedType(el)
                    const hidden = el?.matches?.('aside') && type === 'footnote'
                    if (hidden) {
                        el.removeAttribute('hidden')
                        el.style.display = 'block'
                    }
                    if (el) {
                        let range = raw?.startContainer ? raw : doc.createRange()
                        if (!raw?.startContainer) {
                            if (el.matches('li, aside')) range.selectNodeContents(el)
                            else if (el.matches('dt')) {
                                range.setStartBefore(el)
                                let sibling = el.nextElementSibling
                                let lastDD = null
                                while (sibling?.matches('dd')) {
                                    lastDD = sibling
                                    sibling = sibling.nextElementSibling
                                }
                                range.setEndAfter(lastDD || el)
                            } else if (el.closest('li')) {
                                range.selectNodeContents(el.closest('li'))
                            } else if (singleBlock || findNoteBlock(el) === el) {
                                if (el.matches('p')) {
                                    el.setAttribute('data-bd-footnote-body', '')
                                    range.selectNode(el)
                                }
                                else range.selectNodeContents(el)
                            } else if (el.querySelector('a')) {
                                range.setStartBefore(el)
                                let next = el.nextElementSibling
                                while (next && !next.querySelector('a')) next = next.nextElementSibling
                                if (next) range.setEndBefore(next)
                                else range.setEndAfter(el.parentNode.lastChild)
                            } else {
                                const hasContent = el.textContent?.trim() || el.children.length > 0
                                if (!hasContent && el.parentElement) range.selectNodeContents(el.parentElement)
                                else range.selectNode(el)
                            }
                        }
                        const frag = range.extractContents()
                        doc.body.replaceChildren()
                        doc.body.appendChild(frag)
                    }
                    const detail = { view, href, type, hidden, target: el, requestId }
                    settled = true
                    cleanup()
                    this.dispatchEvent(new CustomEvent('render', { detail }))
                    resolve({ kind: 'open', ...detail })
                } catch (e) {
                    settled = true
                    cleanup()
                    try { view.close() } catch { /* partial init */ }
                    view.remove()
                    reject(e)
                }
            }
            view.addEventListener('load', onLoad)
            view.open(book)
                .then(() => {
                    if (settled) return
                    this.dispatchEvent(new CustomEvent('before-render', { detail: { view, requestId } }))
                    return mount?.(view)
                })
                .then(() => settled ? undefined : view.goTo(index))
                .then(() => {
                    if (!settled) throw new Error('Footnote view did not load')
                })
                .catch(e => {
                    if (settled) return
                    settled = true
                    cleanup()
                    try { view.close() } catch { /* partial init */ }
                    view.remove()
                    reject(e)
                })
        })
    }
    cancel(requestId) {
        const pending = this.#pending.get(requestId)
        if (pending) pending.cancel()
        else this.#cancelled.add(requestId)
    }
    dispose(view) {
        for (const pending of this.#pending.values()) {
            if (pending.view === view) {
                pending.cancel()
                return
            }
        }
        try { view?.close?.() } catch { /* partial init */ }
        view?.remove?.()
    }
    disposeAll() {
        for (const requestId of this.#pending.keys()) this.cancel(requestId)
    }
    handle(book, e, mount) {
        const { a, href, follow, index: sourceIndex } = e.detail
        const inlineText = getDuokanInlineNote(a)
        if (inlineText) {
            e.preventDefault()
            return Promise.resolve({ kind: 'inline', text: inlineText, type: 'footnote' })
        }
        if (!href || isBacklink(a)) return
        const classification = classifyFootnoteReference(a)
        const candidate = follow || classification.kind === 'explicit'
            || this.detectFootnotes && href.includes('#')
                && (isSuperscriptCandidate(a) && !isNumberLinkCluster(a) || isMarkerLink(a))
        if (!candidate) return
        e.preventDefault()
        const requestId = ++this.#nextRequestId
        const result = Promise.resolve().then(() => book.resolveHref(href)).then(async target => {
            if (!target) return { kind: 'fallback', href }
            if (classification.kind !== 'explicit' && !follow) {
                const doc = await book.sections?.[target.index]?.createDocument?.()
                const rawTarget = doc ? target.anchor(doc) : null
                if (!rawTarget) return { kind: 'fallback', href }
                const extracted = extractFootnote(doc, () => rawTarget)
                const section = book.sections[target.index]
                const noteBlock = findNoteBlock(extracted)
                const hasReturnLink = Array.from(extracted.querySelectorAll('a[href]')).some(link => {
                    if (!noteBlock && !isBacklink(link)) return false
                    const href = link.getAttribute('href')
                    return this.isReturnLink(book, section.resolveHref?.(href) ?? href, sourceIndex, a)
                })
                if (classifyFootnoteReference(a, rawTarget, Boolean(hasReturnLink)).kind !== 'heuristic')
                    return { kind: 'fallback', href }
                return this.#showFragment(book, { ...target, singleBlock: true }, href, requestId, mount)
            }
            return this.#showFragment(book, target, href, requestId, mount)
        }).catch(() => ({ kind: 'fallback', href }))
            .finally(() => this.#cancelled.delete(requestId))
        result.requestId = requestId
        return result
    }
}
