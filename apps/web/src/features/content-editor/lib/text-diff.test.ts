import { expect, it } from 'vitest'

import { getProseDiffRows, getSourceDiff, getTextDiff } from './text-diff'

it('highlights a single Chinese-text insertion and retains distant changes in separate blocks', () => {
  const unchanged = `\n\n${'相同的正文。'.repeat(180)}\n\n`
  const before = `第一段。${unchanged}中间一段。${unchanged}最后一段。`
  const after = `第一段1。${unchanged}中间一节。${unchanged}最后一段！`
  const { blocks, omittedAfter } = getTextDiff(before, after)

  expect(blocks.map((block) => block.pieces.filter((piece) => piece.kind !== 'context'))).toEqual([
    [{ kind: 'added', text: '1' }],
    [{ kind: 'removed', text: '段' }, { kind: 'added', text: '节' }],
    [{ kind: 'removed', text: '。' }, { kind: 'added', text: '！' }],
  ])
  expect(blocks[1]!.omittedBefore.length).toBeGreaterThan(200)
  for (const [original, excluded] of [[before, 'added'], [after, 'removed']] as const) {
    const restored = blocks.map((block) => block.omittedBefore + block.pieces
      .filter((piece) => piece.kind !== excluded).map((piece) => piece.text).join('')).join('') + omittedAfter
    expect(restored).toBe(original)
  }
})

it('shows old and new prose lines for a one-character insertion, with nearby context', () => {
  const before = '更早一段\n\n前一句。\n\n正在改这句。\n\n后一句。\n\n最后一段'
  const after = before.replace('正在改这句。', '正在改这句。1')
  const { blocks } = getTextDiff(before, after)

  expect(getProseDiffRows(blocks[0]!.pieces)).toEqual([
    { pieces: [{ kind: 'context', text: '更早一段' }] },
    { pieces: [{ kind: 'context', text: '前一句。' }] },
    { wholeLine: 'removed', pieces: [{ kind: 'context', text: '正在改这句。' }] },
    { wholeLine: 'added', pieces: [{ kind: 'context', text: '正在改这句。' }, { kind: 'added', text: '1' }] },
    { pieces: [{ kind: 'context', text: '后一句。' }] },
    { pieces: [{ kind: 'context', text: '最后一段' }] },
  ])
})

it('keeps newline-only edits visible in the compact prose rows', () => {
  const { blocks } = getTextDiff('第一段\n\n第二段', '第一段\n第二段')
  expect(getProseDiffRows(blocks[0]!.pieces).flatMap((row) => row.pieces)).toContainEqual({ kind: 'removed', text: '\n' })
  const split = getTextDiff('一条长句', '一条\n长句').blocks[0]!
  expect(getProseDiffRows(split.pieces).map((row) => row.pieces.map((piece) => piece.text).join(''))).toEqual([
    '一条长句', '一条\n', '长句',
  ])
})

it('uses original and revised line numbers for insertions and later source edits', () => {
  const before = ['<body>', '<p>A</p>', '<p>B</p>', '<p>C</p>', '<p>D</p>', '<p>E</p>', '</body>'].join('\n')
  const after = before.replace('<p>A', '<hr/>\n<p>A').replace('<p>E', '<p>F')
  const changedRows = getSourceDiff(before, after).flatMap((block) => block.rows).filter((row) => row.wholeLine)

  expect(changedRows.map(({ beforeLine, afterLine, wholeLine }) => [beforeLine, afterLine, wholeLine])).toEqual([
    [undefined, 2, 'added'],
    [6, undefined, 'removed'],
    [undefined, 7, 'added'],
  ])
})
