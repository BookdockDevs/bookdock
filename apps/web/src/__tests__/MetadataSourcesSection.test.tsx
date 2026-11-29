import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import { ApiError } from '@/api/client'
import type { PersonalMetadataSourceView } from '@bookdock/shared'
import MetadataSourcesSection from '@/features/settings/components/MetadataSourcesSection'

const mocks = vi.hoisted(() => ({
  apiGet: vi.fn(),
  apiPost: vi.fn(),
  apiPut: vi.fn(),
  apiDelete: vi.fn(),
  apiUpload: vi.fn(),
  extractZipPreview: vi.fn(),
  notifySuccess: vi.fn(),
  notifyError: vi.fn(),
}))

vi.mock('@/api/client', async () => {
  const actual = await vi.importActual<typeof import('@/api/client')>('@/api/client')
  return {
    ...actual,
    apiGet: mocks.apiGet,
    apiPost: mocks.apiPost,
    apiPut: mocks.apiPut,
    apiDelete: mocks.apiDelete,
    apiUpload: mocks.apiUpload,
  }
})

vi.mock('@/lib/personal-source-zip', () => ({
  extractZipPreview: mocks.extractZipPreview,
}))

vi.mock('@/lib/notifications', () => ({
  notify: {
    success: mocks.notifySuccess,
    error: mocks.notifyError,
  },
}))

vi.mock('@/hooks/useTranslation', () => ({
  useTranslation: () => (key: string, params?: Record<string, unknown>) => (
    params ? `${key}:${JSON.stringify(params)}` : key
  ),
}))

vi.mock('@/stores/auth.store', () => ({
  useAuthStore: (selector: (state: { user: { id: string } | null }) => unknown) => selector({ user: { id: 'u1' } }),
}))

function renderSection() {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(
    <QueryClientProvider client={queryClient}>
      <MetadataSourcesSection />
    </QueryClientProvider>,
  )
}

describe('MetadataSourcesSection', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    localStorage.clear()
    mocks.apiGet.mockImplementation(async (path: string) => {
      if (path === '/integrations/metadata-lookup/config') {
        return { data: { weread: false, googlebooks: false, keys: {} } }
      }
      if (path === '/integrations/personal-sources') {
        return { data: [] }
      }
      return { data: {} }
    })
    mocks.extractZipPreview.mockImplementation(async (file: File) => ({
      iconUrl: null,
      name: file.name.replace(/\.zip$/i, ''),
    }))
  })

  it('remembers the last selected add-source mode across reopen and remount', async () => {
    const view = renderSection()

    fireEvent.click(screen.getByRole('button', { name: 'metadataLookup.addSource' }))
    const zipTab = screen.getByRole('button', { name: 'metadataLookup.sourceModeZip' })
    const githubTab = screen.getByRole('button', { name: 'metadataLookup.sourceModeGitHub' })
    expect(githubTab).toHaveAttribute('aria-pressed', 'true')

    fireEvent.click(zipTab)
    expect(zipTab).toHaveAttribute('aria-pressed', 'true')
    expect(screen.getByText('metadataLookup.sourceDropHint')).toBeInTheDocument()

    fireEvent.click(screen.getByRole('button', { name: 'metadataLookup.cancel' }))
    fireEvent.click(screen.getByRole('button', { name: 'metadataLookup.addSource' }))
    expect(screen.getByRole('button', { name: 'metadataLookup.sourceModeZip' })).toHaveAttribute('aria-pressed', 'true')

    view.unmount()
    renderSection()
    fireEvent.click(screen.getByRole('button', { name: 'metadataLookup.addSource' }))
    expect(screen.getByRole('button', { name: 'metadataLookup.sourceModeZip' })).toHaveAttribute('aria-pressed', 'true')
  })

  it('supports selecting and installing multiple ZIP packages at once while rejecting non-ZIP files', async () => {
    mocks.apiUpload.mockResolvedValue({ data: { sourceId: 'src1' } })
    renderSection()

    fireEvent.click(screen.getByRole('button', { name: 'metadataLookup.addSource' }))
    fireEvent.click(screen.getByRole('button', { name: 'metadataLookup.sourceModeZip' }))

    const input = document.querySelector('input[type="file"]') as HTMLInputElement
    expect(input.multiple).toBe(true)

    const zipA = new File(['a'], 'source-a.zip', { type: 'application/zip' })
    const zipB = new File(['b'], 'source-b.zip', { type: 'application/zip' })
    const txt = new File(['c'], 'notes.txt', { type: 'text/plain' })
    fireEvent.change(input, { target: { files: [zipA, txt, zipB] } })

    expect(mocks.notifyError).toHaveBeenCalledWith({ key: 'metadataLookup.sourceZipOnly' })
    await waitFor(() => {
      expect(screen.getByText('source-a')).toBeInTheDocument()
      expect(screen.getByText('source-b')).toBeInTheDocument()
    })
    expect(screen.getByText('metadataLookup.sourceDropHint')).toBeInTheDocument()

    fireEvent.click(screen.getByRole('button', { name: 'metadataLookup.install' }))

    await waitFor(() => {
      expect(mocks.apiUpload).toHaveBeenCalledTimes(2)
    })
    expect(mocks.apiUpload).toHaveBeenNthCalledWith(1, '/integrations/personal-sources/install/zip', zipA)
    expect(mocks.apiUpload).toHaveBeenNthCalledWith(2, '/integrations/personal-sources/install/zip', zipB)
    expect(mocks.notifySuccess).toHaveBeenCalledWith({
      key: 'metadataLookup.installMultipleSuccess',
      params: { count: 2 },
    })
    expect(screen.queryByRole('dialog')).toBeNull()
  })

  it('keeps failed ZIP items with inline errors when a multi-ZIP install partially fails', async () => {
    const zipA = new File(['a'], 'source-a.zip', { type: 'application/zip' })
    const zipB = new File(['b'], 'source-b.zip', { type: 'application/zip' })
    mocks.apiUpload
      .mockResolvedValueOnce({ data: { sourceId: 'src1' } })
      .mockRejectedValueOnce(new ApiError('VALIDATION_ERROR', 'Bad package'))

    renderSection()
    fireEvent.click(screen.getByRole('button', { name: 'metadataLookup.addSource' }))
    fireEvent.click(screen.getByRole('button', { name: 'metadataLookup.sourceModeZip' }))

    const input = document.querySelector('input[type="file"]') as HTMLInputElement
    fireEvent.change(input, { target: { files: [zipA, zipB] } })

    await waitFor(() => {
      expect(screen.getByText('source-a')).toBeInTheDocument()
      expect(screen.getByText('source-b')).toBeInTheDocument()
    })

    fireEvent.click(screen.getByRole('button', { name: 'metadataLookup.install' }))

    await waitFor(() => {
      expect(mocks.notifyError).toHaveBeenCalledWith({
        key: 'metadataLookup.installPartialError',
        params: { installed: 1, failed: 1 },
      })
    })
    expect(screen.queryByText('source-a')).toBeNull()
    expect(screen.getByText('source-b')).toBeInTheDocument()
    expect(screen.getByRole('alert')).toHaveTextContent('errors.invalidInput')
  })

  it('deletes a source only after confirmation and closes the confirm on success', async () => {
    const source: PersonalMetadataSourceView = {
      sourceId: 'src1', name: '我的来源', version: '0.1.0', originType: 'zip', hasIcon: false, hasDetail: false, createdAt: 1,
    }
    mocks.apiGet.mockImplementation(async (path: string) => {
      if (path === '/integrations/personal-sources') return { data: [source] }
      return { data: {} }
    })
    mocks.apiDelete.mockResolvedValueOnce({ data: { success: true } })
    renderSection()

    fireEvent.click(await screen.findByRole('button', { name: 'metadataLookup.deleteSource' }))
    expect(screen.getByRole('alertdialog')).toBeInTheDocument()
    expect(mocks.apiDelete).not.toHaveBeenCalled()

    fireEvent.click(screen.getByRole('button', { name: 'metadataLookup.deleteSourceConfirmAction' }))
    await waitFor(() => expect(mocks.apiDelete).toHaveBeenCalledWith('/integrations/personal-sources/src1'))
    // The confirm releases only once the deletion has settled.
    await waitFor(() => expect(screen.queryByRole('alertdialog')).not.toBeInTheDocument())
    expect(mocks.notifySuccess).toHaveBeenCalledWith({ key: 'metadataLookup.deleteSourceSuccess' })
  })

  it('keeps the source delete confirm open with an inline error when deletion fails', async () => {
    const source: PersonalMetadataSourceView = {
      sourceId: 'src1', name: '我的来源', version: '0.1.0', originType: 'zip', hasIcon: false, hasDetail: false, createdAt: 1,
    }
    mocks.apiGet.mockImplementation(async (path: string) => {
      if (path === '/integrations/personal-sources') return { data: [source] }
      return { data: {} }
    })
    mocks.apiDelete.mockRejectedValueOnce(new ApiError('VALIDATION_ERROR', 'Bad source'))
    renderSection()

    fireEvent.click(await screen.findByRole('button', { name: 'metadataLookup.deleteSource' }))
    fireEvent.click(screen.getByRole('button', { name: 'metadataLookup.deleteSourceConfirmAction' }))

    await waitFor(() => expect(screen.getByRole('alert')).toBeInTheDocument())
    expect(screen.getByRole('alertdialog')).toBeInTheDocument()
    expect(mocks.apiDelete).toHaveBeenCalledTimes(1)
    expect(mocks.notifyError).not.toHaveBeenCalled()
  })

  it('shows a configuration entry for sources with variables and saves filled values', async () => {
    const source: PersonalMetadataSourceView = {
      sourceId: 'vars1', name: '变量源', version: '1.0.0', originType: 'zip', hasIcon: false, hasDetail: false,
      variables: [{ key: 'api_key', label: 'API Key', secret: true, required: true }, { key: 'base_url', label: 'Base URL' }],
      variablesReady: false, createdAt: 1,
    }
    mocks.apiGet.mockImplementation(async (path: string) => {
      if (path === '/integrations/personal-sources') return { data: [source] }
      if (path === '/integrations/personal-sources/vars1/variables') {
        return { data: { sourceId: 'vars1', variables: source.variables, values: {}, secrets: { api_key: false } } }
      }
      return { data: {} }
    })
    mocks.apiPut.mockResolvedValue({ data: { sourceId: 'vars1', variables: source.variables, values: {}, secrets: { api_key: true } } })
    renderSection()

    expect(await screen.findByRole('button', { name: 'metadataLookup.configureSource 变量源' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'metadataLookup.configureSource 变量源' })).toHaveTextContent('metadataLookup.notConfigured')
    fireEvent.click(screen.getByRole('button', { name: 'metadataLookup.configureSource 变量源' }))

    fireEvent.change(await screen.findByLabelText('API Key'), { target: { value: 'token-1' } })
    fireEvent.change(screen.getByLabelText('Base URL'), { target: { value: 'https://x.example' } })
    fireEvent.click(screen.getByRole('button', { name: 'metadataLookup.save' }))

    await waitFor(() => {
      expect(mocks.apiPut).toHaveBeenCalledWith('/integrations/personal-sources/vars1/variables', {
        values: { api_key: 'token-1', base_url: 'https://x.example' },
      })
    })
    await waitFor(() => expect(mocks.notifySuccess).toHaveBeenCalledWith({ key: 'metadataLookup.variablesSaved' }))
  })
})
