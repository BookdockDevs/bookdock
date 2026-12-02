import { describe, it, expect, vi } from 'vitest'
import { render, screen, fireEvent } from '@testing-library/react'
import UploadSheet from '../features/library/components/UploadSheet'
import type { UploadItem } from '../features/library/hooks'

vi.mock('@/hooks/useTranslation', () => ({ useTranslation: () => (key: string) => key }))

function makeItems(overrides: Partial<UploadItem>[]): UploadItem[] {
  return overrides.map((o, i) => ({
    id: `up-${i}`,
    name: `book${i}.epub`,
    file: new File([], `book${i}.epub`),
    status: 'queued' as const,
    progress: 0,
    ...o,
  }))
}

const navigateMock = vi.fn()
vi.mock('@tanstack/react-router', () => ({
  useNavigate: () => navigateMock,
}))

const mockUseUploadBooks = vi.fn()
const mockUseShelves = vi.fn()
const mockUseTags = vi.fn()
const mockUseUploadSettings = vi.fn()
const mockUseStorageConnections = vi.fn().mockReturnValue({ data: { data: [] }, isLoading: false })
vi.mock('../features/library/hooks', () => ({
  useUploadBooks: (...args: unknown[]) => mockUseUploadBooks(...args),
  useShelves: (...args: unknown[]) => mockUseShelves(...args),
  useTags: (...args: unknown[]) => mockUseTags(...args),
  useUploadSettings: () => mockUseUploadSettings(),
}))
vi.mock('@/api/hooks/useStorageConnections', () => ({
  useStorageConnections: () => mockUseStorageConnections(),
  useStorageConnectionLs: () => ({ data: { data: [] }, isLoading: false, isError: false, refetch: vi.fn() }),
  useStorageConnectionImport: () => ({ mutate: vi.fn(), isPending: false }),
}))

function uploadOverrides(overrides: Partial<ReturnType<typeof defaultUpload>> = {}) {
  return { ...defaultUpload(), ...overrides }
}

function defaultUpload() {
  return {
    items: [], addFiles: vi.fn(), startUpload: vi.fn(), retry: vi.fn(), retryAll: vi.fn(),
    abortAll: vi.fn(), pruneSettled: vi.fn(), continueUpload: vi.fn(), isUploading: false, clearQueue: vi.fn(),
  }
}

function fileDropData(files: File[]) {
  return { dataTransfer: { files, types: ['Files'] } }
}

describe('UploadSheet', () => {
  it('offers explicit continuation for a matching TXT without opening the candidate as a finished upload', () => {
    const continueUpload = vi.fn()
    mockUseUploadBooks.mockReturnValue(uploadOverrides({
      continueUpload,
      items: makeItems([{ status: 'corresponding', corresponding: { id: 'A', title: 'Existing A' } }]),
    }))
    render(<UploadSheet open onClose={vi.fn()} />)
    expect(screen.getByText('library.uploadCorresponding')).toBeTruthy()
    expect(screen.queryByText('library.uploadReadNow')).toBeNull()
    fireEvent.click(screen.getByRole('button', { name: 'library.uploadContinue' }))
    expect(continueUpload).toHaveBeenCalledWith('up-0')
  })
  beforeEach(() => {
    localStorage.clear()
    mockUseShelves.mockReturnValue({ data: { data: [] } })
    mockUseTags.mockReturnValue({ data: { data: [] } })
    mockUseUploadBooks.mockReturnValue(defaultUpload())
    mockUseUploadSettings.mockReturnValue({ maxBytes: undefined, normalizeTitle: true })
  })

  it('inherits the current shelf without exposing a destination selector', () => {
    const addFiles = vi.fn()
    mockUseUploadBooks.mockReturnValue(uploadOverrides({ addFiles }))
    render(<UploadSheet open onClose={vi.fn()} shelfId="current-shelf" initialSource="local" />)
    expect(screen.queryByRole('combobox')).toBeNull()
    fireEvent.change(document.querySelector('input[type="file"]')!, { target: { files: [new File(['book'], 'book.txt')] } })
    expect(addFiles).toHaveBeenCalledWith(expect.anything(), { destination: 'local', maxBytes: undefined, shelfId: 'current-shelf', tags: [] })
  })

  it('offers cancel-upload while running, and the header X still closes without aborting', () => {
    const clearQueue = vi.fn()
    const abortAll = vi.fn()
    const onClose = vi.fn()
    mockUseUploadBooks.mockReturnValue(
      uploadOverrides({ items: makeItems([{ status: 'uploading', progress: 10 }]), isUploading: true, clearQueue, abortAll }),
    )
    render(<UploadSheet open onClose={onClose} />)

    // The X keeps closing while the upload runs: closing is not cancelling.
    // It is named "close" here so the word "cancel" belongs to the footer alone.
    fireEvent.click(screen.getByRole('button', { name: 'library.close' }))
    expect(clearQueue).toHaveBeenCalled()
    expect(onClose).toHaveBeenCalled()
    expect(abortAll).not.toHaveBeenCalled()

    fireEvent.click(screen.getByRole('button', { name: 'library.uploadCancel' }))
    expect(abortAll).toHaveBeenCalled()
  })

  it('starts pending uploads only after clicking the upload button', () => {
    const startUpload = vi.fn()
    mockUseUploadBooks.mockReturnValue(
      uploadOverrides({ items: makeItems([{ status: 'pending' }]), startUpload }),
    )
    render(<UploadSheet open onClose={vi.fn()} initialSource="local" />)
    expect(screen.getByText('localLibrary.addPending')).toBeTruthy()
    fireEvent.click(screen.getByRole('button', { name: 'localLibrary.addAction' }))
    expect(startUpload).toHaveBeenCalled()
  })

  it('dropped files auto-start while picked files stay pending', () => {
    const addFiles = vi.fn()
    mockUseUploadBooks.mockReturnValue(uploadOverrides({ addFiles }))
    render(<UploadSheet open onClose={vi.fn()} initialSource="local" />)
    const dropZone = screen.getByText('library.uploadHint').parentElement!.parentElement!
    const file = new File([], 'book.epub')
    fireEvent.drop(dropZone, fileDropData([file]))
    expect(addFiles).toHaveBeenCalledTimes(1)
    expect(addFiles).toHaveBeenCalledWith(expect.anything(), { autoStart: true, destination: 'local', maxBytes: undefined, shelfId: undefined, tags: [] })

    addFiles.mockClear()
    const input = document.querySelector('input[type="file"]') as HTMLInputElement
    fireEvent.change(input, { target: { files: [file] } })
    expect(addFiles).toHaveBeenCalledWith(expect.anything(), { destination: 'local', maxBytes: undefined, shelfId: undefined, tags: [] })
  })

  it('reports settled successes once', () => {
    const onUploaded = vi.fn()
    mockUseUploadBooks.mockReturnValue(uploadOverrides({
      items: makeItems([{ status: 'success', bookVersionId: 'v9' }]),
    }))
    const { rerender } = render(<UploadSheet open onClose={vi.fn()} onUploaded={onUploaded} />)
    expect(onUploaded).toHaveBeenCalledWith(['v9'])
    rerender(<UploadSheet open onClose={vi.fn()} onUploaded={onUploaded} />)
    expect(onUploaded).toHaveBeenCalledTimes(1)
  })

  it('shows the not-moved note on a duplicate whose requested shelf differs', () => {
    mockUseUploadBooks.mockReturnValue(
      uploadOverrides({
        items: makeItems([{ status: 'duplicate', shelfId: 'shelf-2', messageKey: 'library.uploadDuplicateNotMoved' }]),
      }),
    )
    render(<UploadSheet open onClose={vi.fn()} />)
    expect(screen.getByText('library.uploadDuplicateNotMoved')).toBeTruthy()
    expect(screen.queryByText('library.uploadDuplicate')).toBeNull()
  })

  it('retries an errored item', () => {
    const retry = vi.fn()
    mockUseUploadBooks.mockReturnValue(
      uploadOverrides({ items: makeItems([{ status: 'error', messageKey: 'library.uploadFailed' }]), retry }),
    )
    render(<UploadSheet open onClose={vi.fn()} />)
    fireEvent.click(screen.getByText('library.uploadRetry'))
    expect(retry).toHaveBeenCalledWith('up-0')
  })

  it('hides the retry for a failure that a retry cannot change', () => {
    // Too large / unsupported are verdicts about the file: the same bytes earn the
    // same answer, and the message already says what to do instead.
    const retry = vi.fn()
    mockUseUploadBooks.mockReturnValue(
      uploadOverrides({ items: makeItems([{ status: 'error', messageKey: 'errors.uploadTooLarge', retryable: false }]), retry }),
    )
    render(<UploadSheet open onClose={vi.fn()} />)
    expect(screen.getByText('errors.uploadTooLarge')).toBeTruthy()
    expect(screen.queryByText('library.uploadRetry')).toBeNull()
  })

  it('still offers retry-all when one failure can be retried', () => {
    mockUseUploadBooks.mockReturnValue(
      uploadOverrides({ items: makeItems([{ status: 'error', retryable: false }, { status: 'error' }]) }),
    )
    render(<UploadSheet open onClose={vi.fn()} />)
    expect(screen.getByRole('button', { name: 'library.uploadRetryAll' })).toBeTruthy()
  })

  it('keeps done as the action when the finished book is unreadable', () => {
    mockUseUploadBooks.mockReturnValue(
      uploadOverrides({ items: makeItems([{ status: 'success' }]) }),
    )
    render(<UploadSheet open onClose={vi.fn()} />)
    expect(screen.queryByRole('button', { name: 'library.startReading' })).toBeNull()
    expect(screen.getByRole('button', { name: 'library.done' })).toBeTruthy()
  })

  it('switches the upload destination inside the panel for both dropped and picked files', () => {
    const addFiles = vi.fn()
    mockUseUploadBooks.mockReturnValue(uploadOverrides({ addFiles }))
    mockUseUploadSettings.mockReturnValue({ maxBytes: 1024, normalizeTitle: true })
    render(<UploadSheet open onClose={vi.fn()} initialSource="server" />)

    const serverBtn = screen.getByRole('button', { name: 'library.sourceRemote' })
    const localBtn = screen.getByRole('button', { name: 'library.sourceLocal' })
    expect(screen.getByText('localLibrary.add')).toHaveClass('sr-only')
    expect(serverBtn).toHaveAttribute('aria-pressed', 'true')
    expect(localBtn).toHaveAttribute('aria-pressed', 'false')

    fireEvent.click(localBtn)
    expect(localBtn).toHaveAttribute('aria-pressed', 'true')

    const panel = screen.getByRole('heading', { name: /localLibrary\.add/ }).parentElement!
    fireEvent.drop(panel, fileDropData([new File([], 'dropped.epub')]))
    expect(addFiles).toHaveBeenCalledWith(expect.anything(), expect.objectContaining({ destination: 'local', maxBytes: undefined }))

    addFiles.mockClear()
    const input = document.querySelector('input[type="file"]') as HTMLInputElement
    fireEvent.change(input, { target: { files: [new File([], 'picked.epub')] } })
    expect(addFiles).toHaveBeenCalledWith(expect.anything(), expect.objectContaining({ destination: 'local', maxBytes: undefined }))
  })

  it('hides the destination switch for bound targets and when server upload is disabled', () => {
    const { rerender } = render(
      <UploadSheet
        open
        onClose={vi.fn()}
        target={{ url: '/libraries/lib-1/books', invalidateKeys: [] }}
      />,
    )
    expect(screen.queryByRole('group', { name: 'library.addDestination' })).toBeNull()

    rerender(<UploadSheet open onClose={vi.fn()} serverUploadDisabled />)
    expect(screen.getByRole('heading', { name: 'localLibrary.add' })).toBeTruthy()
    expect(screen.getByText('localLibrary.add')).not.toHaveClass('sr-only')
    expect(screen.queryByRole('group', { name: 'library.addDestination' })).toBeNull()
    expect(screen.queryByRole('button', { name: /library\.uploadLocal/ })).toBeNull()
  })

  it('keeps the chosen destination when files are dropped onto the modal from a drive browser', () => {
    localStorage.setItem('bookdock:last_upload_source', 'conn_1')
    const addFiles = vi.fn()
    mockUseUploadBooks.mockReturnValue(uploadOverrides({ addFiles }))
    mockUseStorageConnections.mockReturnValue({
      data: {
        data: [
          { id: 'conn_1', name: 'My NAS', provider: 'webdav' },
        ],
      },
      isLoading: false,
    })
    render(<UploadSheet open onClose={vi.fn()} />)
    expect(screen.getByRole('button', { name: /My NAS/ })).toBeTruthy()

    const panel = screen.getByRole('heading', { name: /localLibrary\.add/ }).parentElement!
    fireEvent.drop(panel, fileDropData([new File([], 'dropped.epub')]))

    expect(addFiles).toHaveBeenCalled()
    expect(addFiles.mock.calls.at(-1)?.[1]).toMatchObject({ destination: 'server' })
    expect(localStorage.getItem('bookdock:last_upload_source')).toBe('local')
  })
})
