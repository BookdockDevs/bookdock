import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, fireEvent, render, screen } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import type { TocRuleRes } from '@bookdock/shared'

import i18n from '@/i18n/i18n'
import { decodeTxtInWorker } from '@/features/local-library/prepare-txt-worker'
import { decodeEditorTxtFile } from '../hooks/useEditorContent'
import ContentToolDialog from './ContentToolDialog'

vi.mock('@/features/local-library/prepare-txt-worker', () => ({ decodeTxtInWorker: vi.fn() }))
vi.mock('../hooks/useEditorContent', () => ({ decodeEditorTxtFile: vi.fn() }))
vi.mock('@/api/hooks/useTocRules', () => ({
  useCreateTocRule: () => ({ mutate: vi.fn(), isPending: false }),
  useUpdateTocRule: () => ({ mutate: vi.fn(), isPending: false }),
}))

const rule: TocRuleRes = {
  id: 'chapter-rule',
  name: '章节标题',
  enabled: true,
  sortOrder: 1,
  patterns: [{ level: 1, regex: '^第.+章$', replacement: null, enabled: true }],
  builtIn: false,
  createdAt: 1,
  updatedAt: 1,
}

describe('ContentToolDialog', () => {
  beforeEach(async () => {
    await i18n.changeLanguage('zh-CN')
    vi.mocked(decodeTxtInWorker).mockReset()
    vi.mocked(decodeEditorTxtFile).mockReset()
  })

  it('chooses the matching rule, predicts continuation, and applies the selected import range to the draft', () => {
    const onApply = vi.fn()
    render(<ContentToolDialog
      mode="add"
      bookId="book-1"
      initialText={`第一章\n\n${'已有正文。'.repeat(250)}\n\n第二章\n\n${'续写正文。'.repeat(250)}\n\n第三章\n\n续写`}
      rules={[rule]}
      existingUnits={[{ id: 'one', title: '第一章', content: '已有', level: 0 }]}
      unitCount={1}
      defaultInsertIndex={0}
      onApply={onApply}
      onClose={vi.fn()}
    />)

    expect(screen.getByText('即时预览')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: '展开已忽略的 1 章' })).toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: '导入到草稿' }))

    const [units, insertIndex, selection] = onApply.mock.calls[0]!
    expect(units.map((unit) => unit.title)).toEqual(['第二章', '第三章'])
    expect(units[0]?.content).toContain('续写正文。')
    expect(units[1]?.content).toBe('续写')
    expect(insertIndex).toBe(1)
    expect(selection).toEqual({ ruleId: 'chapter-rule', patterns: rule.patterns, label: '章节标题', auto: true })
  })

  it('validates and applies book-specific directory rules with canonical levels', () => {
    const onApply = vi.fn()
    render(<QueryClientProvider client={new QueryClient()}><ContentToolDialog
      mode="rechapter"
      bookId="book-1"
      initialText={'第一节\n\n内容'}
      rules={[]}
      existingUnits={[]}
      unitCount={0}
      defaultInsertIndex={0}
      onApply={onApply}
      onClose={vi.fn()}
    /></QueryClientProvider>)

    fireEvent.click(screen.getByLabelText('新建目录规则'))
    fireEvent.click(screen.getByRole('button', { name: '仅本书' }))
    fireEvent.click(screen.getByRole('button', { name: '删除该层级' }))
    fireEvent.click(screen.getByRole('button', { name: '保存并应用' }))
    expect(screen.getByRole('alert')).toHaveTextContent('至少添加一个目录层级')
    fireEvent.click(screen.getByRole('button', { name: '添加层级' }))
    fireEvent.change(screen.getByRole('textbox', { name: '第1层正则表达式' }), { target: { value: '[' } })
    fireEvent.click(screen.getByRole('button', { name: '保存并应用' }))
    expect(screen.queryByText('至少添加一个目录层级')).not.toBeInTheDocument()
    fireEvent.change(screen.getByRole('textbox', { name: '第1层正则表达式' }), { target: { value: '^第一节$' } })
    fireEvent.click(screen.getByRole('button', { name: '保存并应用' }))
    fireEvent.click(screen.getByRole('button', { name: '应用到草稿' }))

    expect(onApply).toHaveBeenCalledWith(
      [{ id: expect.any(String), title: '第一节', content: '内容', level: 1 }],
      0,
      { ruleId: 'custom', patterns: [{ level: 1, regex: '^第一节$', replacement: null, enabled: true }], label: '本书专属规则', auto: false },
    )
  })

  it('decodes imported files locally in the worker without uploading to the server', async () => {
    vi.mocked(decodeTxtInWorker).mockResolvedValueOnce({ text: '第一章\n\n本地解码正文', encoding: 'UTF-8' })
    render(<ContentToolDialog
      mode="add"
      bookId="book-1"
      initialText=""
      rules={[]}
      existingUnits={[]}
      unitCount={0}
      defaultInsertIndex={0}
      onApply={vi.fn()}
      onClose={vi.fn()}
    />)
    const file = new File(['bytes'], 'import.txt', { type: 'text/plain' })
    fireEvent.change(screen.getByLabelText('选择 TXT 文件'), { target: { files: [file] } })

    expect(await screen.findByRole('textbox', { name: '粘贴文本' })).toHaveValue('第一章\n\n本地解码正文')
    expect(decodeTxtInWorker).toHaveBeenCalledWith(file, expect.any(AbortSignal))
    expect(decodeEditorTxtFile).not.toHaveBeenCalled()
  })

  it('falls back to the server text detector when local worker decoding fails', async () => {
    vi.mocked(decodeTxtInWorker).mockRejectedValueOnce(new Error('worker failed'))
    vi.mocked(decodeEditorTxtFile).mockResolvedValueOnce({ data: { text: '第一章\n\n服务端兜底正文' } })
    render(<ContentToolDialog
      mode="add"
      bookId="book-1"
      initialText=""
      rules={[]}
      existingUnits={[]}
      unitCount={0}
      defaultInsertIndex={0}
      onApply={vi.fn()}
      onClose={vi.fn()}
    />)
    const file = new File(['ignored client bytes'], 'import.txt', { type: 'text/plain' })
    fireEvent.change(screen.getByLabelText('选择 TXT 文件'), { target: { files: [file] } })

    expect(await screen.findByRole('textbox', { name: '粘贴文本' })).toHaveValue('第一章\n\n服务端兜底正文')
    expect(decodeEditorTxtFile).toHaveBeenCalledWith('book-1', file)
  })

  it('blocks an unreadable file and lets the user recover by pasting text', async () => {
    vi.mocked(decodeTxtInWorker).mockRejectedValueOnce(new Error('worker failed'))
    vi.mocked(decodeEditorTxtFile).mockRejectedValueOnce(new Error('server unavailable'))
    const onApply = vi.fn()
    render(<ContentToolDialog mode="add" bookId="book-1" initialText="" rules={[]} existingUnits={[]} unitCount={0} defaultInsertIndex={0} onApply={onApply} onClose={vi.fn()} />)
    const file = new File(['bytes'], 'import.txt', { type: 'text/plain' })
    fireEvent.change(screen.getByLabelText('选择 TXT 文件'), { target: { files: [file] } })
    expect(await screen.findByRole('alert')).toHaveTextContent('无法读取文件或识别编码')
    const importButton = screen.getByRole('button', { name: '导入到草稿' })
    expect(importButton).toBeDisabled()

    fireEvent.click(screen.getByRole('tab', { name: '粘贴文本' }))
    fireEvent.change(screen.getByRole('textbox', { name: '粘贴文本' }), {
      target: { value: '第一章\n\n手动粘贴的正文' },
    })
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    expect(importButton).toBeEnabled()
    fireEvent.click(importButton)
    expect(onApply.mock.calls[0]?.[0]).toEqual([
      expect.objectContaining({ title: '第一章', content: '手动粘贴的正文' }),
    ])
  })

  it('keeps pasted text when a cancelled file decode finishes late', async () => {
    let finishDecode!: (result: Awaited<ReturnType<typeof decodeTxtInWorker>>) => void
    vi.mocked(decodeTxtInWorker).mockImplementationOnce(() => new Promise((resolve) => {
      finishDecode = resolve
    }))
    const onApply = vi.fn()
    render(<ContentToolDialog mode="add" bookId="book-1" initialText="" rules={[]} existingUnits={[]} unitCount={0} defaultInsertIndex={0} onApply={onApply} onClose={vi.fn()} />)
    const file = new File(['bytes'], 'import.txt', { type: 'text/plain' })
    fireEvent.change(screen.getByLabelText('选择 TXT 文件'), { target: { files: [file] } })
    const importButton = screen.getByRole('button', { name: '导入到草稿' })
    expect(importButton).toBeDisabled()

    fireEvent.click(screen.getByRole('tab', { name: '粘贴文本' }))
    const input = screen.getByRole('textbox', { name: '粘贴文本' })
    fireEvent.change(input, { target: { value: '第一章\n\n手动粘贴的正文' } })
    expect(importButton).toBeEnabled()
    expect(vi.mocked(decodeTxtInWorker).mock.calls[0]?.[1].aborted).toBe(true)

    await act(async () => {
      finishDecode({ text: '第一章\n\n文件正文', encoding: 'UTF-8' })
    })

    fireEvent.click(importButton)
    expect(onApply.mock.calls[0]?.[0]).toEqual([
      expect.objectContaining({ title: '第一章', content: '手动粘贴的正文' }),
    ])
  })

  it('supports toggling duplicate skipping and choosing a custom insert position while keeping TOC rule levels', () => {
    const onApply = vi.fn()
    const multiLevelRule: TocRuleRes = {
      id: 'vol-chapter-rule',
      name: '卷章规则',
      enabled: true,
      sortOrder: 1,
      patterns: [
        { level: 1, regex: '^第.+卷$', replacement: null, enabled: true },
        { level: 2, regex: '^(?:第.+章|番外.+)$', replacement: null, enabled: true },
      ],
      builtIn: false,
      createdAt: 1,
      updatedAt: 1,
    }
    render(<ContentToolDialog
      mode="add"
      bookId="book-1"
      initialText={`第一章\n\n${'已有正文。'.repeat(250)}\n\n番外一\n\n额外正文`}
      rules={[multiLevelRule]}
      existingUnits={[
        { id: 'v1', title: '第一卷', content: '', level: 0 },
        { id: 'c1', title: '第一章', content: '已有正文。', level: 1 },
        { id: 'v2', title: '第二卷', content: '', level: 0 },
      ]}
      unitCount={3}
      defaultInsertIndex={2}
      onApply={onApply}
      onClose={vi.fn()}
    />)

    // Turn off duplicate skipping so chapter 1 is included too
    fireEvent.click(screen.getByRole('switch', { name: '忽略重复章节' }))
    expect(screen.queryByRole('button', { name: '展开已忽略的 1 章' })).not.toBeInTheDocument()

    // Click volume 1 in the insert position list to place at end of volume 1 (index 2, after c1)
    fireEvent.click(screen.getByRole('button', { name: '第一卷' }))

    fireEvent.click(screen.getByRole('button', { name: '导入到草稿' }))
    const [units, insertIndex] = onApply.mock.calls[0]!
    expect(units.map((u) => [u.title, u.level])).toEqual([['第一章', 1], ['番外一', 1]])
    expect(insertIndex).toBe(2)
  })

  it('recalculates skipped duplicate chapters dynamically when the insert position changes', () => {
    const onApply = vi.fn()
    render(<ContentToolDialog
      mode="add"
      bookId="book-1"
      initialText={`第一章\n\n正文一\n\n第二章\n\n正文二\n\n第三章\n\n正文三`}
      rules={[rule]}
      existingUnits={[
        { id: 'c1', title: '第一章', content: '正文一', level: 1 },
        { id: 'c2', title: '第二章', content: '正文二', level: 1 },
      ]}
      unitCount={2}
      defaultInsertIndex={1}
      onApply={onApply}
      onClose={vi.fn()}
    />)

    // Default position is end (after c2): ignores chapters 1 & 2
    expect(screen.getByRole('button', { name: '展开已忽略的 2 章' })).toBeInTheDocument()

    // Move insert position to after c1 (index 1): dynamically ignores only chapter 1
    fireEvent.click(screen.getByRole('button', { name: '当前章后' }))
    expect(screen.getByRole('button', { name: '展开已忽略的 1 章' })).toBeInTheDocument()

    fireEvent.click(screen.getByRole('button', { name: '导入到草稿' }))
    const [units, insertIndex] = onApply.mock.calls[0]!
    expect(units.map((u) => u.title)).toEqual(['第二章', '第三章'])
    expect(insertIndex).toBe(1)
  })

  it('clears the previous file preview and disables import when replacing with an unreadable file', async () => {
    vi.mocked(decodeTxtInWorker)
      .mockResolvedValueOnce({ text: '第一章\n\n旧文件正文', encoding: 'UTF-8' })
      .mockRejectedValueOnce(new Error('worker failed'))
    vi.mocked(decodeEditorTxtFile).mockRejectedValueOnce(new Error('server failed'))

    render(<ContentToolDialog
      mode="add"
      bookId="book-1"
      initialText=""
      rules={[rule]}
      existingUnits={[]}
      unitCount={0}
      defaultInsertIndex={0}
      onApply={vi.fn()}
      onClose={vi.fn()}
    />)

    const fileInput = screen.getByLabelText('选择 TXT 文件')
    fireEvent.change(fileInput, { target: { files: [new File(['a'], 'a.txt', { type: 'text/plain' })] } })
    expect(await screen.findByText('第一章')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: '导入到草稿' })).toBeEnabled()

    fireEvent.change(fileInput, { target: { files: [new File(['b'], 'b.txt', { type: 'text/plain' })] } })
    expect(await screen.findByRole('alert')).toHaveTextContent('无法读取文件或识别编码')
    expect(screen.queryByText('第一章')).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: '导入到草稿' })).toBeDisabled()
  })
})
