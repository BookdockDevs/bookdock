export function createEndOfBook(reader, send, lastReadableSectionIndex) {
  let endOfBookMount
  let endOfBookState = null

  function renderEndOfBookMount() {
    const index = lastReadableSectionIndex()
    if (index < 0) return
    const content = reader.renderer?.getContents?.().find(item => item.index === index)
    const doc = content?.doc
    if (!doc?.body) return
    let mount = doc.getElementById('bookdock-end-of-book')
    let inserted = false
    if (!mount) {
      mount = doc.createElement('div')
      mount.id = 'bookdock-end-of-book'
      const style = doc.createElement('style')
      style.id = 'bookdock-native-eob-style'
      style.textContent = `
        #bookdock-end-of-book { break-before: column; -webkit-column-break-before: always; break-inside: avoid-column; -webkit-column-break-inside: avoid; display: flow-root; color: inherit !important; }
        .bookdock-native-eob, .bookdock-native-eob * { box-sizing: border-box !important; text-indent: 0 !important; }
        .bookdock-native-eob { display: flex !important; flex-direction: column !important; align-items: center !important; margin: 24px auto 16px !important; padding: 12px 16px 8px !important; max-width: 420px !important; width: 100% !important; text-align: center !important; color: var(--bd-theme-text, currentColor) !important; user-select: none !important; -webkit-user-select: none !important; }
        #bookdock-end-of-book[data-reading-mode="page"] .bookdock-native-eob { min-height: calc(100vh - 120px) !important; margin: 0 auto !important; padding: 12px 16px 7vh !important; justify-content: center !important; }
        #bookdock-end-of-book[data-reading-mode="scroll"] .bookdock-native-eob { margin: 56px auto 20px !important; padding: 8px 16px 20px !important; }
        .bookdock-native-eob-divider { display: none !important; }
        #bookdock-end-of-book[data-reading-mode="scroll"] .bookdock-native-eob-divider { display: block !important; width: 44px !important; height: 1px !important; margin: 0 auto 28px !important; background: color-mix(in srgb, currentColor 16%, transparent) !important; }
        .bookdock-native-eob-title { margin: 0 0 6px !important; font-family: "Songti SC", "Source Han Serif SC", "Noto Serif CJK SC", "STSong", serif !important; font-size: 30px !important; font-weight: 600 !important; letter-spacing: .12em !important; line-height: 1.2 !important; }
        .bookdock-native-eob-booktitle { margin: 0 auto 22px !important; max-width: 86% !important; overflow: hidden !important; font-family: -apple-system, BlinkMacSystemFont, "PingFang SC", sans-serif !important; font-size: 13px !important; letter-spacing: .04em !important; opacity: .48 !important; white-space: nowrap !important; text-overflow: ellipsis !important; }
        .bookdock-native-eob-badge-wrap { display: flex !important; flex-direction: column !important; align-items: center !important; margin: 0 auto 24px !important; }
        .bookdock-native-eob-circle { width: 76px !important; height: 76px !important; border-radius: 50% !important; display: flex !important; flex-direction: column !important; align-items: center !important; justify-content: center !important; background: linear-gradient(145deg, #2563eb 0%, #1d4ed8 100%) !important; box-shadow: 0 8px 24px -2px rgba(37, 99, 235, 0.38), inset 0 1px 1px rgba(255, 255, 255, 0.28) !important; color: #ffffff !important; font-family: -apple-system, BlinkMacSystemFont, "SF Pro Display", "PingFang SC", sans-serif !important; }
        .bookdock-native-eob-circle-sub { font-size: 11px !important; font-weight: 500 !important; letter-spacing: .04em !important; opacity: .9 !important; margin-bottom: 2px !important; line-height: 1.1 !important; }
        .bookdock-native-eob-circle-main { font-size: 22px !important; font-weight: 800 !important; line-height: 1 !important; letter-spacing: -.01em !important; font-variant-numeric: tabular-nums !important; }
        .bookdock-native-eob-badge-label { margin-top: 10px !important; font-family: -apple-system, BlinkMacSystemFont, "PingFang SC", sans-serif !important; font-size: 12px !important; font-weight: 500 !important; letter-spacing: .05em !important; opacity: .58 !important; }
        .bookdock-native-eob-card { width: 100% !important; border-radius: 16px !important; border: 1px solid color-mix(in srgb, currentColor 10%, transparent) !important; background: color-mix(in srgb, currentColor 5%, transparent) !important; padding: 14px 12px !important; margin: 0 0 18px !important; }
        .bookdock-native-eob-metrics { display: grid !important; grid-template-columns: repeat(3, 1fr) !important; gap: 4px !important; align-items: flex-start !important; }
        .bookdock-native-eob-col { display: flex !important; flex-direction: column !important; align-items: center !important; justify-content: center !important; padding: 6px 4px !important; margin: 0 !important; border: none !important; border-radius: 10px !important; background: transparent !important; color: inherit !important; font: inherit !important; cursor: pointer !important; -webkit-tap-highlight-color: transparent !important; }
        .bookdock-native-eob-col:active { background: color-mix(in srgb, currentColor 8%, transparent) !important; }
        .bookdock-native-eob-label { margin: 0 0 6px !important; font-family: -apple-system, BlinkMacSystemFont, "PingFang SC", sans-serif !important; font-size: 12px !important; font-weight: 500 !important; line-height: 1.2 !important; letter-spacing: .02em !important; opacity: .52 !important; }
        .bookdock-native-eob-val { display: flex !important; align-items: baseline !important; justify-content: center !important; flex-wrap: nowrap !important; line-height: 1 !important; font-family: -apple-system, BlinkMacSystemFont, "SF Pro Display", sans-serif !important; }
        .bookdock-native-eob-num { font-size: 24px !important; font-weight: 700 !important; letter-spacing: -.02em !important; font-variant-numeric: tabular-nums !important; line-height: 1 !important; }
        .bookdock-native-eob-unit { font-size: 12px !important; font-weight: 500 !important; opacity: .55 !important; margin-left: 2px !important; line-height: 1 !important; }
        .bookdock-native-eob-num + .bookdock-native-eob-unit + .bookdock-native-eob-num { margin-left: 3px !important; }
        .bookdock-native-eob-placeholder { opacity: .45 !important; }
        .bookdock-native-eob-date { margin: 10px 0 0 !important; font-family: -apple-system, BlinkMacSystemFont, "PingFang SC", sans-serif !important; font-size: 11px !important; line-height: 1.2 !important; letter-spacing: .02em !important; opacity: .48 !important; }
        .bookdock-native-eob-actions { display: flex !important; flex-direction: column !important; align-items: center !important; gap: 10px !important; width: 100% !important; }
        .bookdock-native-eob-btn-primary { width: 100% !important; max-width: 300px !important; height: 48px !important; border: none !important; border-radius: 9999px !important; background: var(--bd-theme-text, currentColor) !important; color: var(--bd-theme-bg, Canvas) !important; font-family: -apple-system, BlinkMacSystemFont, "PingFang SC", sans-serif !important; font-size: 15px !important; font-weight: 600 !important; letter-spacing: .04em !important; display: flex !important; align-items: center !important; justify-content: center !important; padding: 0 20px !important; margin: 0 !important; -webkit-tap-highlight-color: transparent !important; }
        .bookdock-native-eob-btn-primary:active { opacity: .86 !important; transform: scale(0.985) !important; }
        .bookdock-native-eob-btn-primary:disabled { opacity: .55 !important; }
        .bookdock-native-eob-review-wrap { display: flex !important; flex-direction: column !important; align-items: center !important; gap: 8px !important; width: 100% !important; }
        .bookdock-native-eob-review-meta { display: flex !important; flex-direction: column !important; align-items: center !important; gap: 4px !important; margin-bottom: 2px !important; }
        .bookdock-native-eob-stars-row { display: flex !important; align-items: center !important; gap: 6px !important; }
        .bookdock-native-eob-stars { display: inline-flex !important; align-items: center !important; gap: 2.5px !important; line-height: 1 !important; }
        .bookdock-native-eob-star { width: 15px !important; height: 15px !important; display: block !important; flex-shrink: 0 !important; }
        .bookdock-native-eob-rating-num { font-family: -apple-system, BlinkMacSystemFont, "SF Pro Display", sans-serif !important; font-size: 13px !important; font-weight: 600 !important; opacity: .8 !important; font-variant-numeric: tabular-nums !important; }
        .bookdock-native-eob-review-title { max-width: 280px !important; overflow: hidden !important; text-overflow: ellipsis !important; white-space: nowrap !important; font-family: -apple-system, BlinkMacSystemFont, "PingFang SC", sans-serif !important; font-size: 12px !important; opacity: .56 !important; }
        .bookdock-native-eob-btn-secondary { width: 100% !important; max-width: 300px !important; height: 44px !important; border-radius: 9999px !important; border: 1px solid color-mix(in srgb, currentColor 14%, transparent) !important; background: color-mix(in srgb, currentColor 7%, transparent) !important; color: inherit !important; font-family: -apple-system, BlinkMacSystemFont, "PingFang SC", sans-serif !important; font-size: 14px !important; font-weight: 500 !important; display: flex !important; align-items: center !important; justify-content: center !important; gap: 6px !important; padding: 0 18px !important; margin: 0 !important; -webkit-tap-highlight-color: transparent !important; }
        .bookdock-native-eob-btn-secondary:active { background: color-mix(in srgb, currentColor 12%, transparent) !important; }
        .bookdock-native-eob-links { display: flex !important; align-items: center !important; justify-content: center !important; gap: 14px !important; margin-top: 4px !important; }
        .bookdock-native-eob-link { border: none !important; background: transparent !important; color: inherit !important; opacity: .56 !important; font-family: -apple-system, BlinkMacSystemFont, "PingFang SC", sans-serif !important; font-size: 13px !important; font-weight: 500 !important; line-height: 1.4 !important; padding: 6px 8px !important; margin: 0 !important; -webkit-tap-highlight-color: transparent !important; }
        .bookdock-native-eob-link:active { opacity: .9 !important; }
        .bookdock-native-eob-dot { opacity: .28 !important; font-size: 12px !important; }
        .bookdock-native-eob [hidden] { display: none !important; }
      `
      doc.head?.appendChild(style)
      mount.innerHTML = `
        <div class="bookdock-native-eob" data-tts-skip="true">
          <div class="bookdock-native-eob-divider" aria-hidden="true"></div>
          <div class="bookdock-native-eob-title"></div>
          <div class="bookdock-native-eob-booktitle"></div>
          <div class="bookdock-native-eob-badge-wrap" hidden>
            <div class="bookdock-native-eob-circle">
              <span class="bookdock-native-eob-circle-sub"></span>
              <span class="bookdock-native-eob-circle-main"></span>
            </div>
            <span class="bookdock-native-eob-badge-label"></span>
          </div>
          <div class="bookdock-native-eob-card">
            <div class="bookdock-native-eob-metrics">
              <button type="button" class="bookdock-native-eob-col" data-action="stats">
                <span class="bookdock-native-eob-label" data-label="duration">累计时长</span>
                <span class="bookdock-native-eob-val" data-field="duration"></span>
              </button>
              <button type="button" class="bookdock-native-eob-col" data-action="stats">
                <span class="bookdock-native-eob-label" data-label="days">阅读天数</span>
                <span class="bookdock-native-eob-val" data-field="days"></span>
              </button>
              <button type="button" class="bookdock-native-eob-col" data-action="notes">
                <span class="bookdock-native-eob-label" data-label="notes">想法笔记</span>
                <span class="bookdock-native-eob-val" data-field="notes"></span>
              </button>
            </div>
            <div class="bookdock-native-eob-date" hidden></div>
          </div>
          <div class="bookdock-native-eob-actions">
            <button type="button" class="bookdock-native-eob-btn-primary" data-action="finish">标记为已读完</button>
            <div class="bookdock-native-eob-review-wrap" hidden>
              <div class="bookdock-native-eob-review-meta" hidden>
                <div class="bookdock-native-eob-stars-row" hidden>
                  <span class="bookdock-native-eob-stars"></span>
                  <span class="bookdock-native-eob-rating-num"></span>
                </div>
                <div class="bookdock-native-eob-review-title" hidden></div>
              </div>
              <button type="button" class="bookdock-native-eob-btn-secondary" data-action="review">
                <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                  <path d="M12 20h9"></path>
                  <path d="M16.5 3.5a2.121 2.121 0 0 1 3 3L7 19l-4 1 1-4L16.5 3.5z"></path>
                </svg>
                <span data-field="reviewLabel">写书评</span>
              </button>
            </div>
            <div class="bookdock-native-eob-links">
              <button type="button" class="bookdock-native-eob-link" data-action="close" hidden>返回书库</button>
            </div>
          </div>
        </div>`
      mount.addEventListener('click', event => {
        const target = event.target?.closest?.('[data-action]')
        if (!target) return
        event.stopPropagation()
        const action = target.getAttribute('data-action')
        if (action) send('end-of-book-action', { action })
      })
      doc.body.appendChild(mount)
      inserted = true
    }
    mount.className = 'bookdock-end-of-book-mount'
    const previousPadding = mount.style.paddingBottom
    const scrolling = reader.renderer?.getAttribute?.('flow') === 'scrolled'
    mount.dataset.readingMode = scrolling ? 'scroll' : 'page'
    const footerVisible = reader.renderer?.hasAttribute?.('show-footer') === true
    const bottomReserve = scrolling
      ? Math.max(footerVisible ? 96 : 32, Math.round(window.innerHeight * 0.08))
      : 0
    mount.style.setProperty('padding-bottom', `${bottomReserve}px`, 'important')
    endOfBookMount = mount
    applyEndOfBookState()
    if (inserted || previousPadding !== `${bottomReserve}px`) reader.renderer?.refreshContent?.(index)
  }

  function renderStarsSvg(doc, value) {
    const frag = doc.createDocumentFragment()
    const pathD = 'M12 2.5l2.95 5.98 6.6.96-4.78 4.66 1.13 6.58L12 17.57l-5.9 3.11 1.13-6.58L2.45 9.44l6.6-.96L12 2.5z'
    const ns = 'http://www.w3.org/2000/svg'
    for (let whole = 1; whole <= 5; whole++) {
      const fill = Math.min(Math.max(value - (whole - 1), 0), 1)
      const isHalf = fill > 0 && fill < 1
      const svg = doc.createElementNS(ns, 'svg')
      svg.setAttribute('viewBox', '0 0 24 24')
      svg.setAttribute('class', 'bookdock-native-eob-star')
      svg.setAttribute('aria-hidden', 'true')
      const gradId = `bd-native-star-${whole}`
      if (isHalf) {
        const defs = doc.createElementNS(ns, 'defs')
        const grad = doc.createElementNS(ns, 'linearGradient')
        grad.setAttribute('id', gradId)
        grad.setAttribute('x1', '0')
        grad.setAttribute('x2', '1')
        grad.setAttribute('y1', '0')
        grad.setAttribute('y2', '0')
        const stop1 = doc.createElementNS(ns, 'stop')
        stop1.setAttribute('offset', `${fill * 100}%`)
        stop1.setAttribute('stop-color', '#f59e0b')
        const stop2 = doc.createElementNS(ns, 'stop')
        stop2.setAttribute('offset', `${fill * 100}%`)
        stop2.setAttribute('stop-color', 'currentColor')
        stop2.setAttribute('stop-opacity', '0.22')
        grad.appendChild(stop1)
        grad.appendChild(stop2)
        defs.appendChild(grad)
        svg.appendChild(defs)
      }
      const path = doc.createElementNS(ns, 'path')
      path.setAttribute('d', pathD)
      path.setAttribute('fill', isHalf ? `url(#${gradId})` : (fill >= 1 ? '#f59e0b' : 'currentColor'))
      path.setAttribute('opacity', isHalf || fill >= 1 ? '1' : '0.22')
      svg.appendChild(path)
      frag.appendChild(svg)
    }
    return frag
  }

  function setMetricValue(doc, el, pairs, placeholder) {
    if (!el) return
    el.textContent = ''
    if (placeholder) {
      const span = doc.createElement('span')
      span.className = 'bookdock-native-eob-num bookdock-native-eob-placeholder'
      span.textContent = '—'
      el.appendChild(span)
      return
    }
    for (const [num, unit] of pairs) {
      const numEl = doc.createElement('span')
      numEl.className = 'bookdock-native-eob-num'
      numEl.textContent = String(num)
      el.appendChild(numEl)
      if (unit) {
        const unitEl = doc.createElement('span')
        unitEl.className = 'bookdock-native-eob-unit'
        unitEl.textContent = String(unit)
        el.appendChild(unitEl)
      }
    }
  }

  function applyEndOfBookState() {
    const mount = endOfBookMount
    if (!mount || !endOfBookState) return
    const doc = mount.ownerDocument
    const state = endOfBookState
    const title = mount.querySelector('.bookdock-native-eob-title')
    const bookTitle = mount.querySelector('.bookdock-native-eob-booktitle')
    const badgeWrap = mount.querySelector('.bookdock-native-eob-badge-wrap')
    const badgeSub = mount.querySelector('.bookdock-native-eob-circle-sub')
    const badgeMain = mount.querySelector('.bookdock-native-eob-circle-main')
    const badgeLabel = mount.querySelector('.bookdock-native-eob-badge-label')
    const durationLabel = mount.querySelector('[data-label="duration"]')
    const daysLabel = mount.querySelector('[data-label="days"]')
    const notesLabel = mount.querySelector('[data-label="notes"]')
    const duration = mount.querySelector('[data-field="duration"]')
    const days = mount.querySelector('[data-field="days"]')
    const notes = mount.querySelector('[data-field="notes"]')
    const date = mount.querySelector('.bookdock-native-eob-date')
    const finish = mount.querySelector('[data-action="finish"]')
    const reviewWrap = mount.querySelector('.bookdock-native-eob-review-wrap')
    const reviewMeta = mount.querySelector('.bookdock-native-eob-review-meta')
    const starsRow = mount.querySelector('.bookdock-native-eob-stars-row')
    const starsEl = mount.querySelector('.bookdock-native-eob-stars')
    const ratingNum = mount.querySelector('.bookdock-native-eob-rating-num')
    const reviewTitle = mount.querySelector('.bookdock-native-eob-review-title')
    const reviewLabel = mount.querySelector('[data-field="reviewLabel"]')
    const linksWrap = mount.querySelector('.bookdock-native-eob-links')
    const close = mount.querySelector('[data-action="close"]')

    if (title) title.textContent = state.finished ? (state.finishedTitle ?? '已读完') : (state.endTitle ?? '全书完')
    if (bookTitle) {
      const cleaned = String(state.title ?? '').replace(/^《|》$/g, '')
      bookTitle.textContent = cleaned ? `《${cleaned}》` : ''
      bookTitle.hidden = !cleaned
    }
    if (badgeWrap) badgeWrap.hidden = !state.finished
    if (badgeSub) badgeSub.textContent = state.finishedRankPrefix ?? '读完的第'
    if (badgeMain) badgeMain.textContent = state.finishedRankText ?? '1 本'
    if (badgeLabel) badgeLabel.textContent = state.achievementLabel ?? '阅读成就'

    if (durationLabel) durationLabel.textContent = state.durationLabel ?? '累计时长'
    if (daysLabel) daysLabel.textContent = state.daysLabel ?? '阅读天数'
    if (notesLabel) notesLabel.textContent = state.notesLabel ?? '想法笔记'

    const pending = state.statsPending === true
    const hours = Number(state.durationHours ?? 0)
    const minutes = Number(state.durationMinutes ?? 0)
    const durationPairs = hours > 0
      ? (minutes > 0
        ? [[hours, state.hoursUnit ?? '小时'], [minutes, state.minutesUnit ?? '分钟']]
        : [[hours, state.hoursUnit ?? '小时']])
      : [[minutes, state.minutesUnit ?? '分钟']]
    setMetricValue(doc, duration, durationPairs, pending)
    setMetricValue(doc, days, [[Number(state.readingDays ?? 0), state.daysUnit ?? '天']], pending)
    setMetricValue(doc, notes, [[Number(state.annotationCount ?? 0), state.notesUnit ?? '条']], false)

    const started = state.startedText ?? ''
    if (date) {
      date.textContent = started
      date.hidden = !started
    }
    if (finish) {
      finish.hidden = state.finished
      finish.disabled = state.busy === true
      finish.textContent = state.busy ? (state.busyLabel ?? '正在标记…') : (state.finishLabel ?? '标记为已读完')
    }
    const showReview = state.finished && state.canReview === true
    if (reviewWrap) reviewWrap.hidden = !showReview
    if (showReview) {
      const hasRating = typeof state.reviewRating === 'number' && state.reviewRating > 0
      const hasReviewTitle = Boolean(state.reviewTitle)
      if (reviewMeta) reviewMeta.hidden = !hasRating && !hasReviewTitle
      if (starsRow) starsRow.hidden = !hasRating
      if (starsEl && hasRating) {
        starsEl.textContent = ''
        starsEl.appendChild(renderStarsSvg(doc, state.reviewRating))
      }
      if (ratingNum && hasRating) ratingNum.textContent = state.reviewRating.toFixed(1)
      if (reviewTitle) {
        reviewTitle.textContent = hasReviewTitle ? `“${state.reviewTitle}”` : ''
        reviewTitle.hidden = !hasReviewTitle
      }
      if (reviewLabel) reviewLabel.textContent = state.reviewLabel ?? '写书评'
    }
    if (close) {
      close.hidden = !state.finished
      close.textContent = state.closeLabel ?? '返回书库'
    }
    if (linksWrap) {
      linksWrap.hidden = !state.finished
    }
  }

  function setEndOfBookState(state) {
    endOfBookState = state && typeof state === 'object' ? state : null
    applyEndOfBookState()
  }

  function stableEndOfBookCfi(index, mount) {
    const doc = mount?.ownerDocument
    if (!doc?.body || typeof reader.getCFI !== 'function') return null
    const walker = doc.createTreeWalker(doc.body, NodeFilter.SHOW_TEXT)
    let lastText
    let node
    while ((node = walker.nextNode())) {
      if (mount.contains(node)) continue
      if (node.nodeValue?.trim()) lastText = node
    }
    if (!lastText?.nodeValue) return null
    const range = doc.createRange()
    range.setStart(lastText, lastText.nodeValue.length)
    range.collapse(true)
    const cfi = reader.getCFI(index, range)
    return typeof cfi === 'string' && cfi.startsWith('epubcfi(') ? cfi : null
  }

  function positionAtEndOfBookMount() {
    const range = reader.lastLocation?.range
    const mount = endOfBookMount
    const index = lastReadableSectionIndex()
    if (!range || !mount || index < 0) return null
    try {
      if (mount.contains(range.startContainer)
        || mount.contains(range.endContainer)
        || range.intersectsNode?.(mount)) {
        return stableEndOfBookCfi(index, mount)
      }
    } catch {
      // Ignore ranges from a section that was detached during navigation.
    }
    return null
  }

  window.addEventListener('resize', renderEndOfBookMount)
  return { render: renderEndOfBookMount, position: positionAtEndOfBookMount, setState: setEndOfBookState }
}
