import { beforeEach, describe, expect, it, vi } from 'vitest'
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'

import { apiGet } from '@/api/client'
import { useFonts } from '@/api/hooks/useFonts'
import i18n from '../i18n/i18n'
import ShareCardDialog from '../features/reader/components/share/ShareCardDialog'
import { loadShareCardPrefs, saveShareCardPrefs } from '../features/reader/components/share/card-prefs'
import { embedCardFonts } from '../features/reader/components/share/embed-fonts'
import { copyCardBlob, downloadCardBlob, getCardBlob } from '../features/reader/components/share/export-image'
import { useFontLoaderStore } from '../features/reader/fonts'
import { useReaderState } from '../features/reader/state/reader-state'

vi.mock('../features/reader/components/share/embed-fonts', () => ({ embedCardFonts: vi.fn() }))
vi.mock('../features/reader/components/share/export-image', async (importOriginal) => ({
  ...await importOriginal<typeof import('../features/reader/components/share/export-image')>(),
  getCardBlob: vi.fn(),
  copyCardBlob: vi.fn(),
  downloadCardBlob: vi.fn(),
}))

vi.mock('@/api/client', () => ({
  BASE_URL: '/api/v1',
  apiGet: vi.fn(),
  apiPost: vi.fn(),
  apiPut: vi.fn(),
  apiPatch: vi.fn(),
  apiDelete: vi.fn(),
}))

vi.mock('@/api/hooks/useFonts', () => ({
  useFonts: vi.fn(() => ({ data: { data: [] } })),
}))

// jsdom lacks ResizeObserver (used by the preview scaling effect)
class ResizeObserverStub {
  observe() {}
  unobserve() {}
  disconnect() {}
}
vi.stubGlobal('ResizeObserver', ResizeObserverStub)

const uploadedFont = {
  id: 'up1',
  family: '我的手写体',
  fileName: 'hand.ttf',
  format: 'ttf',
  size: 1024,
  scope: 'user',
  mine: true,
  createdAt: 0,
}

function renderDialog(props: { fallbackTitle?: string; fallbackAuthor?: string } = {}) {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(
    <QueryClientProvider client={queryClient}>
      <ShareCardDialog bookId="b1" {...props} />
    </QueryClientProvider>,
  )
}

describe('ShareCardDialog', () => {
  beforeEach(async () => {
    await i18n.changeLanguage('zh-CN')
    localStorage.clear()
    vi.mocked(embedCardFonts).mockReset().mockResolvedValue('')
    vi.mocked(getCardBlob).mockReset().mockResolvedValue(new Blob(['png'], { type: 'image/png' }))
    vi.mocked(copyCardBlob).mockReset().mockResolvedValue(true)
    vi.mocked(downloadCardBlob).mockReset()
    URL.createObjectURL = vi.fn(() => 'blob:prepared-card')
    URL.revokeObjectURL = vi.fn()
    document.head.querySelectorAll('link[data-bd-font]').forEach((link) => link.remove())
    useFontLoaderStore.setState({ loadedIds: [], loadingIds: [], latinIds: [] })
    vi.mocked(apiGet).mockResolvedValue({ data: { title: '不平静的日常', author: '惰天使' } })
    vi.mocked(useFonts).mockReturnValue({ data: { data: [uploadedFont] } } as ReturnType<typeof useFonts>)
    useReaderState.setState({ shareTarget: { text: '白君确实有招蜂引蝶的资本', chapter: '第三十二章' } })
  })

  it('loads only the selected builtin stylesheet', async () => {
    renderDialog()

    const fontRow = (await screen.findByText('字体', { selector: 'span' })).parentElement!
    const wenkaiChip = Array.from(fontRow.querySelectorAll('button')).find((b) => b.textContent === '霞鹜文楷')!
    expect(wenkaiChip.querySelector('.animate-spin')).toBeNull()
    expect(document.head.querySelectorAll('link[data-bd-font]')).toHaveLength(0)

    fireEvent.click(wenkaiChip)
    expect(loadShareCardPrefs().font).toBe('lxgw-wenkai')
    expect(document.head.querySelectorAll('link[data-bd-font]')).toHaveLength(1)
    expect(document.body.querySelector('.animate-spin')).toBeTruthy()
    // System and uploaded chips never carry a builtin loading status icon.
    const chipByName = (name: string) => Array.from(fontRow.querySelectorAll('button')).find((b) => b.textContent === name)!
    expect(chipByName('宋体').querySelector('svg')).toBeNull()
    expect(chipByName('我的手写体').querySelector('svg')).toBeNull()
  })
  it('renders live card preview immediately and embeds fonts on save and copy', async () => {
    renderDialog()
    expect(await screen.findByText('白君确实有招蜂引蝶的资本')).toBeInTheDocument()
    const save = screen.getByRole('button', { name: '保存图片' })
    const copy = screen.getByRole('button', { name: '复制图片' })
    expect(save).toBeEnabled()
    expect(copy).toBeEnabled()

    fireEvent.click(save)
    await waitFor(() => expect(embedCardFonts).toHaveBeenCalled())
    await waitFor(() => expect(getCardBlob).toHaveBeenCalledTimes(1))
    await waitFor(() => expect(downloadCardBlob).toHaveBeenCalled())

    fireEvent.click(copy)
    await waitFor(() => expect(copyCardBlob).toHaveBeenCalled())
    expect(getCardBlob).toHaveBeenCalledTimes(2)
    expect(await screen.findByRole('button', { name: '已复制' })).toBeInTheDocument()

    // Changing card appearance resets the copied indicator back to the copy label.
    fireEvent.click(screen.getByRole('button', { name: '日历' }))
    expect(screen.getByRole('button', { name: '复制图片' })).toBeInTheDocument()
  })

  it('notifies error and recovers button state when export fails', async () => {
    vi.mocked(embedCardFonts).mockRejectedValueOnce(new Error('font unavailable'))
    renderDialog()
    const save = await screen.findByRole('button', { name: '保存图片' })
    fireEvent.click(save)
    await waitFor(() => expect(save).toBeEnabled())
    expect(downloadCardBlob).not.toHaveBeenCalled()
  })

  it('renders the card with archive metadata when the book detail request fails and a fallback is given', async () => {
    vi.mocked(apiGet).mockRejectedValue(new Error('404'))
    renderDialog({ fallbackTitle: '已归档的书', fallbackAuthor: '佚名' })

    expect(await screen.findByText('已归档的书')).toBeInTheDocument()
    expect(await screen.findByText('佚名')).toBeInTheDocument()
    expect(screen.queryByText('加载失败，请重试')).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: '保存图片' })).toBeEnabled()
  })

  it('still shows the error state when the book detail request fails without a fallback', async () => {
    vi.mocked(apiGet).mockRejectedValue(new Error('404'))
    renderDialog()

    expect(await screen.findByText('加载失败，请重试')).toBeInTheDocument()
    expect(screen.queryByText('保存图片')).not.toBeInTheDocument()
  })

  it('reveals an off-screen selected font and applies edge fade on overflowing rows', async () => {
    saveShareCardPrefs({ ...loadShareCardPrefs(), font: 'lxgw-wenkai' })
    renderDialog()

    const fontLabel = await screen.findByText('字体', { selector: 'span' })
    const scrollRow = fontLabel.nextElementSibling as HTMLDivElement
    const activeChip = scrollRow.querySelector<HTMLButtonElement>('[data-active="true"]')!
    expect(activeChip.textContent).toBe('霞鹜文楷')

    Object.defineProperty(scrollRow, 'clientWidth', { configurable: true, value: 300 })
    Object.defineProperty(scrollRow, 'scrollWidth', { configurable: true, value: 700 })
    Object.defineProperty(activeChip, 'offsetLeft', { configurable: true, value: 460 })
    Object.defineProperty(activeChip, 'offsetWidth', { configurable: true, value: 80 })

    // Reopen dialog session so the initial auto-reveal runs with the measured geometry.
    act(() => {
      useReaderState.setState({ shareTarget: { text: '另一段摘录', chapter: '第三十三章' } })
    })

    await waitFor(() => {
      // Centered: 460 - (300 - 80) / 2 = 350
      expect(scrollRow.scrollLeft).toBe(350)
    })
    expect(scrollRow.dataset.fade).toBe('both')
  })

})
