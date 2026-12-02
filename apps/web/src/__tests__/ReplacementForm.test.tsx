import { beforeEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, render, screen } from '@testing-library/react'

import type { TextReplacementRes } from '@bookdock/shared'

import { useCreateReplacement, useUpdateReplacement } from '@/api/hooks/useReplacements'
import i18n from '../i18n/i18n'
import ReplacementForm from '../features/settings/components/ReplacementForm'
import type { SelectionInfo } from '../features/reader/types'
import { useAuthStore } from '../stores/auth.store'

vi.mock('@/api/hooks/useReplacements', () => ({
  useReplacements: vi.fn(() => ({ data: { data: [] } })),
  useCreateReplacement: vi.fn(() => ({ mutate: vi.fn(), isPending: false })),
  useUpdateReplacement: vi.fn(() => ({ mutate: vi.fn(), isPending: false })),
}))

const selection = (overrides: Partial<SelectionInfo> = {}): SelectionInfo => ({
  cfiRange: 'epubcfi(/6/2!/4/2)',
  text: '错字',
  rawText: '错字',
  rect: { left: 0, top: 0, width: 10, height: 10 },
  startOffset: 42,
  sectionHref: 'chapter-0001.xhtml',
  singleTextNode: true,
  ...overrides,
})

const rule = (overrides: Partial<TextReplacementRes> = {}): TextReplacementRes => ({
  id: 't1',
  bookId: null,
  scope: 'global',
  matchType: 'pattern',
  pattern: '广告词',
  replacement: null,
  isRegex: false,
  applyTo: 'content',
  enabled: true,
  name: null,
  group: null,
  spineHref: null,
  textOffset: null,
  originalText: null,
  createdAt: 0,
  updatedAt: 0,
  ...overrides,
})

const mockCreate = () => {
  const mutation = { mutate: vi.fn(), isPending: false }
  vi.mocked(useCreateReplacement).mockReturnValue(mutation as unknown as ReturnType<typeof useCreateReplacement>)
  return mutation
}

const mockUpdate = () => {
  const mutation = { mutate: vi.fn(), isPending: false }
  vi.mocked(useUpdateReplacement).mockReturnValue(mutation as unknown as ReturnType<typeof useUpdateReplacement>)
  return mutation
}

describe('ReplacementForm', () => {
  beforeEach(async () => {
    await i18n.changeLanguage('zh-CN')
    useAuthStore.setState({ user: null })
    mockCreate()
    mockUpdate()
  })

  describe('create from selection', () => {
    it('defaults to a point patch for a single-node selection and sends the anchors', () => {
      const createReplacement = mockCreate()
      render(<ReplacementForm bookId="b1" selection={selection()} onDone={() => {}} />)

      fireEvent.change(screen.getByLabelText(/替换为/), { target: { value: '对字' } })
      fireEvent.click(screen.getByText('保存'))
      const [body] = createReplacement.mutate.mock.calls[0]
      expect(body).toMatchObject({
        matchType: 'point',
        bookId: 'b1',
        spineHref: 'chapter-0001.xhtml',
        textOffset: 42,
        originalText: '错字',
        replacement: '对字',
      })
    })

    it('falls back to a book-scoped rule when the selection has no point anchors', () => {
      const createReplacement = mockCreate()
      render(
        <ReplacementForm
          bookId="b1"
          selection={selection({ singleTextNode: false, startOffset: undefined, sectionHref: undefined })}
          onDone={() => {}}
        />,
      )

      expect(screen.getByText(/无法建立定点锚点/)).toBeInTheDocument()
      fireEvent.click(screen.getByText('保存'))
      const [body] = createReplacement.mutate.mock.calls[0]
      expect(body).toMatchObject({ matchType: 'pattern', pattern: '错字', bookId: 'b1' })
      expect(body).not.toHaveProperty('spineHref')
    })

    it('creates a point patch when the selection spans multiple text nodes', () => {
      const createReplacement = mockCreate()
      render(
        <ReplacementForm
          bookId="b1"
          selection={selection({ singleTextNode: false, pointText: '错字' })}
          onDone={() => {}}
        />,
      )

      fireEvent.change(screen.getByLabelText(/替换为/), { target: { value: '对字' } })
      fireEvent.click(screen.getByText('保存'))
      const [body] = createReplacement.mutate.mock.calls[0]
      expect(body).toMatchObject({
        matchType: 'point',
        originalText: '错字',
        replacement: '对字',
      })
    })

    it('creates a global pattern rule from "all matches" (no bookId)', () => {
      const createReplacement = mockCreate()
      render(<ReplacementForm bookId="b1" selection={selection()} onDone={() => {}} />)

      fireEvent.click(screen.getByText('所有匹配处'))
      fireEvent.click(screen.getByRole('switch', { name: '正则表达式' }))
      fireEvent.click(screen.getByText('保存'))
      const [body] = createReplacement.mutate.mock.calls[0]
      expect(body).toMatchObject({ matchType: 'pattern', pattern: '错字', isRegex: true })
      expect(body).not.toHaveProperty('bookId')
      expect(body).not.toHaveProperty('spineHref')
    })

    it('uses the edited match text instead of the raw selection', () => {
      const createReplacement = mockCreate()
      render(<ReplacementForm bookId="b1" selection={selection()} onDone={() => {}} />)

      fireEvent.change(screen.getByLabelText(/匹配内容/), { target: { value: '错[字子]' } })
      fireEvent.click(screen.getByText('所有匹配处'))
      fireEvent.click(screen.getByText('保存'))
      const [body] = createReplacement.mutate.mock.calls[0]
      expect(body).toMatchObject({ matchType: 'pattern', pattern: '错[字子]' })
    })

    it('normalizes an empty replacement to null (delete)', () => {
      const createReplacement = mockCreate()
      render(<ReplacementForm bookId="b1" selection={selection()} onDone={() => {}} />)

      fireEvent.click(screen.getByText('保存'))
      const [body] = createReplacement.mutate.mock.calls[0]
      expect(body).toMatchObject({ matchType: 'point', replacement: null })
    })

    it('blocks submit with an empty match field', () => {
      const createReplacement = mockCreate()
      render(<ReplacementForm bookId="b1" selection={selection()} onDone={() => {}} />)

      fireEvent.change(screen.getByLabelText(/匹配内容/), { target: { value: '  ' } })
      fireEvent.click(screen.getByText('保存'))
      expect(screen.getByText(/匹配内容不能为空/)).toBeInTheDocument()
      expect(createReplacement.mutate).not.toHaveBeenCalled()
    })

    it('blocks a pattern rule with an invalid regex', () => {
      const createReplacement = mockCreate()
      render(
        <ReplacementForm
          bookId="b1"
          selection={selection({ text: '([', rawText: '([' })}
          onDone={() => {}}
        />,
      )

      fireEvent.click(screen.getByText('所有匹配处'))
      fireEvent.click(screen.getByRole('switch', { name: '正则表达式' }))
      fireEvent.click(screen.getByText('保存'))
      expect(screen.getByText(/正则表达式无效/)).toBeInTheDocument()
      expect(createReplacement.mutate).not.toHaveBeenCalled()
    })
  })

  describe('create from the rules list', () => {

    it('supports typing a new custom group directly without requiring create button', () => {
      const createReplacement = mockCreate()
      render(<ReplacementForm groups={['排版']} onDone={() => {}} />)

      const groupInput = screen.getByRole('textbox', { name: '分组' })
      fireEvent.change(groupInput, { target: { value: '错别字修正' } })
      expect(screen.queryByRole('listbox')).not.toBeInTheDocument()

      fireEvent.change(screen.getByLabelText(/匹配内容/), { target: { value: '错字' } })
      fireEvent.click(screen.getByText('保存'))
      const [body] = createReplacement.mutate.mock.calls[0]
      expect(body).toMatchObject({ group: '错别字修正', pattern: '错字' })
    })
  })

  describe('availability', () => {
    it('publishes a global rule when the owner picks 共享', () => {
      useAuthStore.setState({ user: { id: 'u1', username: 'owner', role: 'owner' } })
      const createReplacement = mockCreate()
      render(<ReplacementForm onDone={() => {}} />)

      fireEvent.change(screen.getByLabelText(/匹配内容/), { target: { value: '广告' } })
      fireEvent.click(screen.getByRole('button', { name: '共享' }))
      fireEvent.click(screen.getByText('保存'))

      expect(createReplacement.mutate.mock.calls[0]![0]).toMatchObject({ availability: 'instance' })
    })

    it('hides the availability control for a member and never sends the instance scope', () => {
      useAuthStore.setState({ user: { id: 'u2', username: 'member', role: 'member' } })
      const createReplacement = mockCreate()
      render(<ReplacementForm onDone={() => {}} />)

      expect(screen.queryByText('可用范围')).not.toBeInTheDocument()

      fireEvent.change(screen.getByLabelText(/匹配内容/), { target: { value: '广告' } })
      fireEvent.click(screen.getByText('保存'))
      expect(createReplacement.mutate.mock.calls[0]![0]).toMatchObject({ availability: 'user' })
    })
  })

  describe('edit', () => {
    it('edits a pattern rule via the update mutation', () => {
      const updateReplacement = mockUpdate()
      render(<ReplacementForm initial={rule({ name: '去广告', replacement: '' })} onDone={() => {}} />)

      fireEvent.change(screen.getByLabelText(/替换为/), { target: { value: '**' } })
      fireEvent.click(screen.getByText('保存'))
      const [call] = updateReplacement.mutate.mock.calls[0]
      expect(call.body).toMatchObject({ pattern: '广告词', replacement: '**', name: '去广告' })
    })

    it('edits a point patch snapshot without touching its pattern fields', () => {
      const updateReplacement = mockUpdate()
      render(
        <ReplacementForm
          initial={rule({ id: 'p1', pattern: null, matchType: 'point', originalText: '错字', bookId: 'bX', scope: 'book' })}
          bookId="b1"
          onDone={() => {}}
        />,
      )

      fireEvent.change(screen.getByLabelText(/匹配内容/), { target: { value: '新快照' } })
      fireEvent.click(screen.getByText('保存'))
      const [call] = updateReplacement.mutate.mock.calls[0]
      expect(call.body).toMatchObject({ originalText: '新快照' })
      expect(call.body).not.toHaveProperty('pattern')
      expect(call.body).not.toHaveProperty('matchType')
    })

    it('converts a point patch into a global rule (snapshot becomes the pattern)', () => {
      const updateReplacement = mockUpdate()
      render(
        <ReplacementForm
          initial={rule({ id: 'p1', pattern: null, matchType: 'point', originalText: '错字', bookId: 'bX', scope: 'book' })}
          bookId="b1"
          onDone={() => {}}
        />,
      )

      fireEvent.click(screen.getByText('所有匹配处'))
      fireEvent.click(screen.getByText('保存'))
      const [call] = updateReplacement.mutate.mock.calls[0]
      expect(call.body).toMatchObject({ matchType: 'pattern', pattern: '错字', bookId: null })
    })
  })
})
