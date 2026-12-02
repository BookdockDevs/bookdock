import { useState } from 'react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, render, screen, cleanup } from '@testing-library/react'
import i18n from '@/i18n/i18n'
import type { HighlightRuleDef } from '@bookdock/shared'

import HighlightRulesDraftSection from '../HighlightRulesDraftSection'
import { INITIAL_THEME_LIBRARY, readThemeLibrary, serializeThemeLibrary } from '../theme-library'

const dialogueRule: HighlightRuleDef = { id: 'r1', name: '对白', pattern: '「[^」]*」', isRegex: true, enabled: true, style: { backgroundColor: '#F5E3B8' } }

function renderSection(rules: HighlightRuleDef[], onChange = vi.fn()) {
  render(<HighlightRulesDraftSection rules={rules} onChange={onChange} />)
  return onChange
}

describe('HighlightRulesDraftSection', () => {
  beforeEach(async () => {
    await i18n.changeLanguage('zh-CN')
  })

  afterEach(cleanup)

  it('moves a rule up and down without changing identity', () => {
    const rules = [dialogueRule, { ...dialogueRule, id: 'r2', name: '书名号' }]
    const onChange = renderSection(rules)
    const downButtons = screen.getAllByTitle('下移')
    fireEvent.click(downButtons[0]!)
    const moved = onChange.mock.calls[0]![0] as HighlightRuleDef[]
    expect(moved.map((rule) => rule.id)).toEqual(['r2', 'r1'])
  })

  it('starts empty, previews typed text in place, and restores only the saved sample', () => {
    function Editor({ initial, save }: { initial: HighlightRuleDef; save: (rule: HighlightRuleDef) => void }) {
      const [rules, setRules] = useState([initial])
      return <>
        <HighlightRulesDraftSection rules={rules} onChange={setRules} single />
        <button onClick={() => save(rules[0]!)}>保存</button>
      </>
    }
    const save = vi.fn<(rule: HighlightRuleDef) => void>()
    const initial = { ...dialogueRule, isRegex: false, pattern: '三体' }
    const editor = render(<Editor initial={initial} save={save} />)
    const input = screen.getByRole('textbox', { name: '高亮预览' })
    expect(input).toHaveValue('')
    fireEvent.change(input, { target: { value: '我在读《三体》。\n这一行没有命中。' } })
    expect(screen.getByText('三体', { selector: 'span' })).toHaveStyle({ backgroundColor: '#F5E3B8' })
    fireEvent.click(screen.getByRole('button', { name: '保存' }))
    const library = readThemeLibrary(serializeThemeLibrary({ ...INITIAL_THEME_LIBRARY, highlights: [save.mock.calls[0]![0]] }))
    editor.unmount()
    render(<Editor initial={library!.highlights[0]!} save={save} />)
    expect(screen.getByRole('textbox', { name: '高亮预览' })).toHaveValue('我在读《三体》。\n这一行没有命中。')
    fireEvent.change(screen.getByRole('textbox', { name: '高亮预览' }), { target: { value: '' } })
    fireEvent.click(screen.getByRole('button', { name: '保存' }))
    expect(save.mock.calls[1]![0].sampleText).toBeUndefined()
  })

  it('duplicates a rule with a fresh id', () => {
    const onChange = renderSection([dialogueRule])
    fireEvent.click(screen.getAllByTitle('复制规则')[0]!)
    const copied = onChange.mock.calls[0]![0] as HighlightRuleDef[]
    expect(copied).toHaveLength(2)
    expect(copied[1]!.id).not.toBe(dialogueRule.id)
    expect(copied[1]!.name).toBe('对白 2')
  })

  it('shows a located error for an invalid regex and keeps the draft', () => {
    renderSection([{ ...dialogueRule, pattern: '[bad' }])
    fireEvent.click(screen.getByRole('button', { name: '编辑' }))
    expect(screen.getByRole('alert')).toHaveTextContent('正则表达式无效，已保留草稿')
    expect(screen.getByLabelText('匹配内容')).toHaveValue('[bad')
  })

  it('flags a group style beyond the regex group count', () => {
    renderSection([{ ...dialogueRule, groups: [{ index: 3, style: { textColor: '#111111' } }] }])
    fireEvent.click(screen.getByRole('button', { name: '编辑' }))
    expect(screen.getByRole('alert')).toHaveTextContent('捕获组编号超出该正则的分组数')
  })
})
