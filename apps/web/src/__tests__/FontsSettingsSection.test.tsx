import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react'

import type { FontListItem } from '@bookdock/shared'

import { IDBFactory } from 'fake-indexeddb'
import { Blob as NativeBlob, File as NativeFile } from 'node:buffer'
import { webcrypto } from 'node:crypto'

import { useFonts, useDeleteFont, useUpdateFontScope, useUploadFont } from '@/api/hooks/useFonts'
import { useDeviceFontStore } from '../features/device-fonts/store'
import { DeviceFontStore, type DeviceFontMeta } from '../features/device-fonts/db'
import { BUILTIN_FONTS, resolveDualFont } from '../features/reader/fonts'
import { FONT_OPTIONS } from '../features/reader/types'
import i18n from '../i18n/i18n'
import { notify } from '@/lib/notifications'
import FontsSettingsSection from '../features/settings/components/FontsSettingsSection'
import { useAuthStore } from '../stores/auth.store'
import { useUiStore } from '../stores/ui.store'

vi.mock('@/api/hooks/useFonts', () => ({
  useFonts: vi.fn(() => ({ data: { data: [] } })),
  useUploadFont: vi.fn(() => ({ mutateAsync: vi.fn(), isPending: false })),
  useDeleteFont: vi.fn(() => ({ mutateAsync: vi.fn(async () => undefined), isPending: false })),
  useUpdateFontScope: vi.fn(() => ({ mutateAsync: vi.fn(), isPending: false })),
}))

vi.mock('@/lib/notifications', () => ({ notify: { success: vi.fn(), info: vi.fn(), warning: vi.fn(), error: vi.fn() } }))

const fonts: FontListItem[] = [
  { id: 'f1', family: '我的手写体', fileName: 'hand.ttf', format: 'ttf', size: 2 * 1024 * 1024, scope: 'user', mine: true, createdAt: 0 },
  { id: 'f2', family: 'Instance Serif', fileName: 'serif.woff2', format: 'woff2', size: 512 * 1024, scope: 'instance', mine: false, createdAt: 0 },
]

const mockFonts = (list: FontListItem[]) => {
  vi.mocked(useFonts).mockReturnValue({ data: { data: list } } as ReturnType<typeof useFonts>)
}

const deviceFont: DeviceFontMeta = {
  id: 'device-row1',
  family: 'Device SimSun',
  fileName: 'device-simsun.ttf',
  format: 'ttf',
  size: 4096,
  contentHash: 'hash',
  createdAt: 0,
}

describe('FontsSettingsSection', () => {
  beforeEach(async () => {
    vi.clearAllMocks()
    // Device font removals hit IndexedDB directly; a fresh in-memory factory
    // keeps them deterministic without touching any real data
    vi.stubGlobal('indexedDB', new IDBFactory())
    vi.stubGlobal('crypto', webcrypto)
    vi.stubGlobal('Blob', NativeBlob)
    vi.stubGlobal('File', NativeFile)
    await i18n.changeLanguage('zh-CN')
    useAuthStore.setState({ user: { id: 'reader', username: 'reader', role: 'member' } })
    useUiStore.setState({ fontPreferences: {}, fontOrder: [], fontFamily: 'serif' })
    useDeviceFontStore.setState({ status: 'ready', fonts: [], preferences: {}, order: [], selection: { primary: null, cjk: null } })
    vi.mocked(useDeleteFont).mockReturnValue({ mutateAsync: vi.fn(async () => undefined), isPending: false } as unknown as ReturnType<typeof useDeleteFont>)
    vi.mocked(useUpdateFontScope).mockReturnValue({ mutateAsync: vi.fn().mockResolvedValue(undefined), isPending: false } as unknown as ReturnType<typeof useUpdateFontScope>)
    mockFonts(fonts)
  })

  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('uses the saved order and exposes reorder handles only while sorting', () => {
    useUiStore.setState({ fontOrder: ['f1', 'serif', 'lxgw-wenkai'] })
    render(<FontsSettingsSection />)

    const rows = Array.from(document.querySelectorAll('ul > li'))
    expect(rows.slice(0, 3).map((row) => row.querySelector('p')?.textContent?.trim())).toEqual([
      '我的手写体',
      '宋体',
      '霞鹜文楷',
    ])
    expect(screen.queryAllByRole('button', { name: '调整字体顺序' })).toHaveLength(0)
    fireEvent.click(screen.getByRole('button', { name: '进入编辑模式' }))
    expect(screen.getAllByRole('button', { name: '调整字体顺序' })).toHaveLength(FONT_OPTIONS.length + BUILTIN_FONTS.length + fonts.length)
    fireEvent.click(screen.getByRole('button', { name: '退出编辑模式' }))
    expect(screen.queryAllByRole('button', { name: '调整字体顺序' })).toHaveLength(0)
  })

  it('hides scope editing and other people\'s delete button for non-owners', () => {
    render(<FontsSettingsSection />)

    expect(screen.queryByText('转为实例')).not.toBeInTheDocument()
    expect(screen.queryByText('转为个人')).not.toBeInTheDocument()
    expect(screen.queryAllByRole('button', { name: '删除' })).toHaveLength(0)
    fireEvent.click(screen.getByRole('button', { name: '进入编辑模式' }))
    expect(screen.getAllByRole('button', { name: '删除' })).toHaveLength(1)
  })

  it('lets the owner edit the uploaded font scope', async () => {
    useAuthStore.setState({ user: { id: 'u1', username: 'owner', role: 'owner' } })
    const updateScope = { mutateAsync: vi.fn().mockResolvedValue(undefined), isPending: false }
    vi.mocked(useUpdateFontScope).mockReturnValue(updateScope as unknown as ReturnType<typeof useUpdateFontScope>)
    render(<FontsSettingsSection />)

    fireEvent.click(screen.getByRole('button', { name: '进入编辑模式' }))
    fireEvent.click(screen.getAllByRole('button', { name: '编辑字体' })[0])
    expect(screen.getByText('hand.ttf')).toBeInTheDocument()
    expect(screen.queryByText('类型')).not.toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: '共享' }))
    fireEvent.click(screen.getByRole('button', { name: '保存' }))

    await waitFor(() => expect(updateScope.mutateAsync).toHaveBeenCalledWith({ id: 'f1', scope: 'instance' }))
  })

  it('toggles visibility and persists a per-user font preference', () => {
    render(<FontsSettingsSection />)

    const customRow = Array.from(document.querySelectorAll('ul > li')).find((row) => row.querySelector('p')?.textContent?.trim() === '我的手写体')!
    fireEvent.click(customRow.querySelector('[role="switch"]')!)

    expect(useUiStore.getState().fontPreferences.f1).toEqual({ enabled: false })
  })

  it('deletes a font after confirmation', async () => {
    const deleteFont = { mutateAsync: vi.fn(async () => undefined), isPending: false }
    vi.mocked(useDeleteFont).mockReturnValue(deleteFont as unknown as ReturnType<typeof useDeleteFont>)
    render(<FontsSettingsSection />)

    fireEvent.click(screen.getByRole('button', { name: '进入编辑模式' }))
    fireEvent.click(screen.getAllByRole('button', { name: '删除' })[0])
    expect(screen.getByText('确定要删除字体“我的手写体”吗？')).toBeInTheDocument()
    fireEvent.click(screen.getAllByRole('button', { name: '删除' }).at(-1)!)
    await waitFor(() => expect(deleteFont.mutateAsync).toHaveBeenCalledWith('f1'))
    // The confirm closes only after the deletion has actually settled.
    await waitFor(() => expect(screen.queryByText('确定要删除字体“我的手写体”吗？')).not.toBeInTheDocument())
    expect(notify.success).toHaveBeenCalledWith({ key: 'toast.fontDeleted' })
  })

  it('still offers device import when the instance keeps member resource uploads off', () => {
    useAuthStore.setState({ user: { id: 'u2', username: 'member', role: 'member' } })
    render(<FontsSettingsSection canUploadResources={false} />)

    fireEvent.click(screen.getByRole('button', { name: '添加字体' }))
    expect(screen.getByText('添加到本机')).toBeInTheDocument()
    expect(screen.queryByText('添加到服务器')).not.toBeInTheDocument()
  })

  it('offers device import to guests and lists device fonts when the server font list fails', async () => {
    useAuthStore.setState({ user: null })
    vi.mocked(useFonts).mockReturnValue({ data: undefined, isPending: false, isError: true, isFetching: false, refetch: vi.fn() } as unknown as ReturnType<typeof useFonts>)
    useDeviceFontStore.setState({ status: 'ready', fonts: [deviceFont], preferences: { [deviceFont.id]: { displayName: '手写体' } }, order: [], selection: { primary: null, cjk: null } })
    render(<FontsSettingsSection canUploadResources={false} />)

    // The server query can fail without blocking the browser's fonts.
    expect(screen.getByText('宋体')).toBeInTheDocument()
    expect(screen.getByText('手写体')).toBeInTheDocument()
    expect(screen.getByText('本机')).toBeInTheDocument()
    expect(screen.queryByText('仅自己')).not.toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: '添加字体' }))
    expect(screen.getByText('添加到本机')).toBeInTheDocument()
    expect(screen.queryByText('添加到服务器')).not.toBeInTheDocument()
  })

  it('downloads one offline copy as a guest and preserves its built-in selection', async () => {
    useAuthStore.setState({ user: null })
    const response = new Response(Uint8Array.from([0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0]))
    const fetchFont = vi.fn().mockResolvedValue(response)
    vi.stubGlobal('fetch', fetchFont)
    render(<FontsSettingsSection canUploadResources={false} />)

    const row = within(screen.getByText('霞鹜文楷').closest('li')!)
    expect(fetchFont).not.toHaveBeenCalled()
    fireEvent.click(row.getByRole('button', { name: '下载到本机' }))
    await waitFor(() => {
      expect(row.queryByRole('button', { name: '下载到本机' })).not.toBeInTheDocument()
      expect(row.queryByRole('button', { name: '取消' })).not.toBeInTheDocument()
    })
    expect(fetchFont).toHaveBeenCalledTimes(1)
    const fonts = await new DeviceFontStore().list()
    const stored = fonts.find((font) => font.builtinId === 'lxgw-wenkai')!
    expect(await new DeviceFontStore().getBlob(stored.id)).not.toBeNull()
    const local = resolveDualFont('lxgw-wenkai', 'sans-serif', [], {}, [], { fonts, preferences: {}, order: [] },
      { [stored.id]: 'blob:local-font' }, false)
    expect(local.css).toContain('blob:local-font')
    expect(local.css).not.toContain('@import')
    expect(local.primary.builtin).toBeUndefined()

    fireEvent.click(screen.getByRole('button', { name: '进入编辑模式' }))
    fireEvent.click(row.getByRole('button', { name: '移除下载' }))
    const confirmation = await screen.findByRole('alertdialog')
    fireEvent.click(within(confirmation).getByRole('button', { name: '移除下载' }))
    await waitFor(() => expect(row.queryByRole('button', { name: '移除下载' })).not.toBeInTheDocument())
    expect(await new DeviceFontStore().getBlob(stored.id)).toBeNull()
  })

  it('routes device renames to the device store instead of the synced preferences', async () => {
    useDeviceFontStore.setState({ status: 'ready', fonts: [deviceFont], preferences: {}, order: [], selection: { primary: null, cjk: null } })
    render(<FontsSettingsSection />)

    fireEvent.click(screen.getByRole('button', { name: '进入编辑模式' }))
    const deviceRow = Array.from(document.querySelectorAll('ul > li')).find((row) => row.querySelector('p')?.textContent?.trim() === 'Device SimSun')!
    fireEvent.click(deviceRow.querySelector('button[aria-label="编辑字体"]')!)
    const input = screen.getByLabelText('显示名称')
    fireEvent.change(input, { target: { value: '我的本机体' } })
    fireEvent.click(screen.getByRole('button', { name: '保存' }))

    await waitFor(() => {
      expect(useDeviceFontStore.getState().preferences[deviceFont.id]).toEqual({ displayName: '我的本机体' })
    })
    expect(useUiStore.getState().fontPreferences[deviceFont.id]).toBeUndefined()
  })

  it('deletes a device font without any server request', async () => {
    const deleteFont = { mutate: vi.fn(), isPending: false }
    vi.mocked(useDeleteFont).mockReturnValue(deleteFont as unknown as ReturnType<typeof useDeleteFont>)
    useDeviceFontStore.setState({ status: 'ready', fonts: [deviceFont], preferences: {}, order: [deviceFont.id], selection: { primary: deviceFont.id, cjk: null } })
    render(<FontsSettingsSection />)

    fireEvent.click(screen.getByRole('button', { name: '进入编辑模式' }))
    const deviceRow = Array.from(document.querySelectorAll('ul > li')).find((row) => row.querySelector('p')?.textContent?.trim() === 'Device SimSun')!
    fireEvent.click(deviceRow.querySelector('button[aria-label="删除"]')!)
    expect(screen.getByText('确定要删除字体“Device SimSun”吗？')).toBeInTheDocument()
    fireEvent.click(screen.getAllByRole('button', { name: '删除' }).at(-1)!)

    await waitFor(() => {
      expect(useDeviceFontStore.getState().fonts).toHaveLength(0)
      expect(useDeviceFontStore.getState().selection).toEqual({ primary: null, cjk: null })
    })
    expect(deleteFont.mutate).not.toHaveBeenCalled()
  })

  it('commits sorting into separate synced and device order lists', () => {
    useDeviceFontStore.setState({ status: 'ready', fonts: [deviceFont], preferences: {}, order: [deviceFont.id], selection: { primary: null, cjk: null } })
    render(<FontsSettingsSection />)

    fireEvent.click(screen.getByRole('button', { name: '进入编辑模式' }))
    fireEvent.click(screen.getByRole('button', { name: '退出编辑模式' }))

    // The unchanged draft keeps device ids out of the synced fontOrder
    expect(useUiStore.getState().fontOrder).not.toContain(deviceFont.id)
    expect(useDeviceFontStore.getState().order).toContain(deviceFont.id)
  })
  it('summarizes a mixed font upload once after all files finish', async () => {
    const upload = vi.fn().mockResolvedValueOnce({ data: { id: 'new-font' } }).mockRejectedValueOnce(new Error('Invalid font'))
    vi.mocked(useUploadFont).mockReturnValue({ mutateAsync: upload, isPending: false } as unknown as ReturnType<typeof useUploadFont>)
    render(<FontsSettingsSection />)
    fireEvent.change(document.querySelector('input[type="file"]')!, { target: { files: [new File(['a'], 'a.ttf'), new File(['b'], 'b.ttf')] } })
    await waitFor(() => expect(notify.warning).toHaveBeenCalledWith({ key: 'settings.fontUploadPartial', params: { succeeded: 1, duplicated: 0, failed: 1 } }))
    expect(upload).toHaveBeenCalledTimes(2)
    expect(notify.error).not.toHaveBeenCalled()
    expect(notify.success).not.toHaveBeenCalled()
  })

  it('treats repeated uploads as existing fonts rather than newly added fonts', async () => {
    const upload = vi.fn().mockResolvedValue({ data: fonts[0] })
    vi.mocked(useUploadFont).mockReturnValue({ mutateAsync: upload, isPending: false } as unknown as ReturnType<typeof useUploadFont>)
    render(<FontsSettingsSection />)
    fireEvent.change(document.querySelector('input[type="file"]')!, { target: { files: [new File(['a'], 'a.ttf'), new File(['a'], 'a.ttf')] } })
    await waitFor(() => expect(notify.info).toHaveBeenCalledWith({ key: 'settings.fontUploadSummary', params: { succeeded: 0, duplicated: 2 } }))
    expect(notify.success).not.toHaveBeenCalled()
  })

})
