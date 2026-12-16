import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import type { DictionaryLibrary } from '@bookdock/shared'

vi.mock('@/hooks/useTranslation', () => ({ useTranslation: () => (key: string) => key }))
vi.mock('../api/client', async (original) => ({ ...await original<typeof import('../api/client')>(), apiGet: vi.fn(), apiPatch: vi.fn(), apiDelete: vi.fn(), apiUpload: vi.fn() }))

import { apiDelete, apiGet, apiPatch, apiUpload } from '../api/client'
import DictionariesSettingsSection from '../features/settings/components/DictionariesSettingsSection'
import { useAuthStore } from '../stores/auth.store'
import { useToastStore } from '../stores/toast.store'

const data: DictionaryLibrary = {
  items: [
    {
      id: 'dict-one',
      name: 'Test dictionary',
      enabled: true,
      size: 1024,
      fileNames: ['test.mdx'],
      createdAt: 1,
      scope: 'user',
      mine: true,
    },
  ],
  rules: {},
  lastUsedId: null,
}

function mount(props: { canImportDictionaries?: boolean } = {}) {
  return render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } })}>
      <DictionariesSettingsSection {...props} />
    </QueryClientProvider>,
  )
}

beforeEach(() => {
  vi.clearAllMocks()
  useAuthStore.setState({ user: { id: 'dictionary-owner', username: 'Reader', role: 'owner' } })
  vi.mocked(apiGet).mockResolvedValue({ data })
  vi.mocked(apiPatch).mockResolvedValue({ data })
  vi.mocked(apiDelete).mockResolvedValue({ data: null })
  vi.mocked(apiUpload).mockResolvedValue({ data: data.items[0] })
})

describe('dictionary management using existing settings components', () => {
  it('uses the standard toggle and edit mode and preserves a failed deletion dialog', async () => {
    mount()
    await screen.findByText('Test dictionary')
    fireEvent.click(screen.getByRole('switch', { name: 'Test dictionary' }))
    await waitFor(() => expect(apiPatch).toHaveBeenCalledWith('/dictionaries/dict-one', { enabled: false }))
    await waitFor(() => expect(screen.getByLabelText('settings.editModeEnter')).not.toBeDisabled())
    fireEvent.click(screen.getByLabelText('settings.editModeEnter'))
    fireEvent.click(screen.getByLabelText('dictionary.delete'))
    vi.mocked(apiDelete).mockRejectedValueOnce(new Error('Failed'))
    fireEvent.click(within(screen.getByRole('alertdialog')).getByRole('button', { name: 'settings.confirmDeleteAction' }))
    await waitFor(() => expect(apiDelete).toHaveBeenCalledOnce())
    expect(screen.getByRole('alertdialog')).toBeInTheDocument()
    await waitFor(() => expect(within(screen.getByRole('alertdialog')).getByRole('button', { name: 'settings.confirmDeleteAction' })).not.toBeDisabled())
    fireEvent.click(within(screen.getByRole('alertdialog')).getByRole('button', { name: 'settings.confirmDeleteAction' }))
    await waitFor(() => expect(screen.queryByRole('alertdialog')).not.toBeInTheDocument())
  })

  it('keeps only the remaining dictionaries in a partially completed confirmation', async () => {
    useToastStore.getState().clearToasts()
    vi.mocked(apiGet).mockResolvedValue({ data: {
      ...data,
      items: [data.items[0], { ...data.items[0], id: 'dict-two', name: 'Second dictionary' }],
    } })
    vi.mocked(apiDelete).mockResolvedValueOnce({ data: null }).mockRejectedValueOnce(new Error('Failed'))

    mount()
    await screen.findByText('Second dictionary')
    fireEvent.click(screen.getByLabelText('settings.editModeEnter'))
    fireEvent.click(screen.getByRole('checkbox', { name: 'settings.ruleSelectAll' }))
    fireEvent.click(screen.getByLabelText('settings.ruleDeleteSelected'))
    const dialog = within(screen.getByRole('alertdialog'))
    fireEvent.click(dialog.getByRole('button', { name: 'settings.confirmDeleteAction' }))

    await waitFor(() => expect(dialog.queryByText('Test dictionary')).toBeNull())
    expect(dialog.getByText('Second dictionary')).toBeInTheDocument()
    expect(useToastStore.getState().toasts).toEqual(expect.arrayContaining([
      expect.objectContaining({ type: 'warning', message: expect.objectContaining({
        key: 'toast.batchDeletionInterrupted', params: expect.objectContaining({ count: 1, remaining: 0 }),
      }) }),
    ]))

    fireEvent.click(dialog.getByRole('button', { name: 'settings.confirmDeleteAction' }))
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull())
    expect(vi.mocked(apiDelete).mock.calls.map(([route]) => route)).toEqual([
      '/dictionaries/dict-one', '/dictionaries/dict-two', '/dictionaries/dict-two',
    ])
  })

  it('imports immediately after selection and permits selecting the same file after failure', async () => {
    let rejectUpload!: (error: Error) => void
    vi.mocked(apiUpload).mockReturnValueOnce(new Promise((_resolve, reject) => { rejectUpload = reject }))
    const view = mount()
    await screen.findByText('Test dictionary')
    const input = view.container.querySelector('input[accept=".mdx,.mdd,.css"]')!
    const files = [new File(['fixture'], 'sample.mdx')]
    fireEvent.change(input, { target: { files } })
    await waitFor(() => expect(apiUpload).toHaveBeenCalledOnce())
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'dictionary.importing' })).toBeDisabled()
    expect(vi.mocked(apiUpload).mock.calls[0]![1].getAll('files')).toEqual(files)
    rejectUpload(new Error('Failed'))
    await waitFor(() => expect(screen.getByRole('button', { name: 'dictionary.add' })).not.toBeDisabled())
    fireEvent.change(input, { target: { files } })
    await waitFor(() => expect(apiUpload).toHaveBeenCalledTimes(2))
  })

  it('does not upload cancelled or invalid selections', async () => {
    const view = mount()
    await screen.findByText('Test dictionary')
    const input = view.container.querySelector('input[accept=".mdx,.mdd,.css"]')!
    fireEvent.change(input, { target: { files: [] } })
    fireEvent.change(input, { target: { files: [new File(['fixture'], 'sample.mdd')] } })
    expect(apiUpload).not.toHaveBeenCalled()
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })

  it('hides MDX upload while keeping rule management available when file uploads are not allowed', async () => {
    const view = mount({ canImportDictionaries: false })
    await screen.findByText('Test dictionary')
    expect(view.container.querySelector('input[accept=".mdx,.mdd,.css"]')).toBeNull()
    expect(screen.getByRole('switch', { name: 'Test dictionary' })).toBeInTheDocument()
    expect(screen.getByLabelText('settings.editModeEnter')).toBeInTheDocument()
  })

  it('enables an online dictionary rule directly with its current revision', async () => {
    vi.mocked(apiGet).mockResolvedValue({
      data: {
        items: [
          {
            id: 'online-one',
            name: 'Wiktionary',
            kind: 'online',
            domain: 'en.wiktionary.org',
            revision: 'rev-1',
            extractMode: 'json',
            enabled: false,
            size: 0,
            fileNames: [],
            createdAt: 1,
            scope: 'user',
            mine: true,
          },
        ],
        rules: {},
        lastUsedId: null,
      },
    })
    mount()
    await screen.findByText('Wiktionary')
    fireEvent.click(screen.getByRole('switch', { name: 'Wiktionary' }))
    expect(screen.queryByRole('alertdialog')).not.toBeInTheDocument()
    await waitFor(() => expect(apiPatch).toHaveBeenCalledWith('/dictionaries/online-one', { enabled: true, revision: 'rev-1' }))
  })

  it('toggles a dictionary optimistically without disabling sibling rows or header controls and rolls back on failure', async () => {
    vi.mocked(apiGet).mockResolvedValue({
      data: {
        ...data,
        items: [data.items[0], { ...data.items[0], id: 'dict-two', name: 'Second dictionary', enabled: false }],
      },
    })
    let rejectToggle!: (error: Error) => void
    vi.mocked(apiPatch).mockReturnValueOnce(new Promise((_resolve, reject) => { rejectToggle = reject }))

    mount()
    await screen.findByText('Second dictionary')
    const firstSwitch = screen.getByRole('switch', { name: 'Test dictionary' })
    const secondSwitch = screen.getByRole('switch', { name: 'Second dictionary' })
    expect(firstSwitch).toHaveAttribute('aria-checked', 'true')
    expect(secondSwitch).toHaveAttribute('aria-checked', 'false')

    fireEvent.click(firstSwitch)
    await waitFor(() => expect(firstSwitch).toHaveAttribute('aria-checked', 'false'))
    expect(firstSwitch).toBeDisabled()
    expect(firstSwitch).toHaveAttribute('aria-busy', 'true')
    expect(secondSwitch).not.toBeDisabled()
    expect(screen.getByLabelText('settings.editModeEnter')).not.toBeDisabled()

    rejectToggle(new Error('Failed'))
    await waitFor(() => expect(firstSwitch).toHaveAttribute('aria-checked', 'true'))
    await waitFor(() => expect(firstSwitch).not.toBeDisabled())
  })
})
