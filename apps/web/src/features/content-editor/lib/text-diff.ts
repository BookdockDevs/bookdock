import { Chunk, diff } from '@codemirror/merge'
import { Text } from '@uiw/react-codemirror'

export interface TextDiffPiece {
  kind: 'context' | 'added' | 'removed'
  text: string
}

export interface TextDiffBlock {
  omittedBefore: string
  pieces: TextDiffPiece[]
}

export interface TextDiffRow {
  pieces: TextDiffPiece[]
  beforeLine?: number
  afterLine?: number
  wholeLine?: 'added' | 'removed'
}

const diffBudget = { scanLimit: 1000, timeout: 50 }
const lowSurrogate = /[\uDC00-\uDFFF]/
const contextLimit = 280

function contextHead(text: string): number {
  const end = contextLimit + Number(lowSurrogate.test(text[contextLimit] ?? ''))
  return text.slice(0, end).match(/^[^\n]*(?:\n+[^\n]+){0,3}\n*/)?.[0].length ?? Math.min(end, text.length)
}

function contextTail(text: string): number {
  const end = Math.max(0, text.length - contextLimit)
  const start = end - Number(lowSurrogate.test(text[end] ?? ''))
  const tail = text.slice(start)
  return text.length - (tail.match(/\n*(?:[^\n]+\n+){0,3}[^\n]*$/)?.[0].length ?? tail.length)
}

export function getInlineDiffPieces(before: string, after: string): TextDiffPiece[] {
  if (before === after) return before ? [{ kind: 'context', text: before }] : []
  const changes = diff(before, after, diffBudget)
  const pieces: TextDiffPiece[] = []
  let end = 0
  for (const change of changes) {
    if (end < change.fromA) pieces.push({ kind: 'context', text: before.slice(end, change.fromA) })
    if (change.fromA < change.toA) pieces.push({ kind: 'removed', text: before.slice(change.fromA, change.toA) })
    if (change.fromB < change.toB) pieces.push({ kind: 'added', text: after.slice(change.fromB, change.toB) })
    end = change.toA
  }
  if (end < before.length) pieces.push({ kind: 'context', text: before.slice(end) })
  return pieces
}

export function getTextDiff(before: string, after: string) {
  const changes = diff(before, after, diffBudget)
  const blocks: TextDiffBlock[] = []
  let end = 0
  let block: TextDiffBlock = { omittedBefore: '', pieces: [] }

  for (const change of changes) {
    const gap = before.slice(end, change.fromA)
    const headEnd = blocks.length ? contextHead(gap) : 0
    const tailStart = contextTail(gap)
    if (headEnd < tailStart) {
      if (blocks.length) block.pieces.push({ kind: 'context', text: gap.slice(0, headEnd) })
      block = {
        omittedBefore: gap.slice(headEnd, tailStart),
        pieces: [{ kind: 'context', text: gap.slice(tailStart) }],
      }
      blocks.push(block)
    } else {
      if (!blocks.length) blocks.push(block)
      if (gap) block.pieces.push({ kind: 'context', text: gap })
    }

    if (change.fromA < change.toA) block.pieces.push({ kind: 'removed', text: before.slice(change.fromA, change.toA) })
    if (change.fromB < change.toB) block.pieces.push({ kind: 'added', text: after.slice(change.fromB, change.toB) })
    end = change.toA
  }

  if (!blocks.length) return { blocks, omittedAfter: '' }
  const safeEnd = end + contextHead(before.slice(end))
  if (end < safeEnd) block.pieces.push({ kind: 'context', text: before.slice(end, safeEnd) })
  return { blocks, omittedAfter: before.slice(safeEnd) }
}

export function getProseDiffRows(pieces: TextDiffPiece[]): TextDiffRow[] {
  const rows: TextDiffRow[] = []
  let group: TextDiffPiece[] = []

  function finishGroup() {
    if (group.every((piece) => piece.kind === 'context')) {
      if (group.some((piece) => piece.text.trim())) rows.push({ pieces: group })
    } else {
      for (const kind of ['removed', 'added'] as const) {
        let line: TextDiffPiece[] = []
        for (const piece of group) {
          if (piece.kind !== 'context' && piece.kind !== kind) continue
          const parts = piece.text.split(/\r?\n/)
          for (const [index, text] of parts.entries()) {
            if (text) line.push({ kind: piece.kind, text })
            if (index === parts.length - 1) continue
            line.push({ kind, text: '\n' })
            rows.push({ pieces: line, wholeLine: kind })
            line = []
          }
        }
        if (line.length) rows.push({ pieces: line, wholeLine: kind })
      }
    }
    group = []
  }

  for (const piece of pieces) {
    if (piece.kind !== 'context') {
      group.push(piece)
      continue
    }
    const lines = piece.text.split(/\r?\n/)
    for (const [index, portion] of lines.entries()) {
      if (portion) group.push({ kind: 'context', text: portion })
      if (index < lines.length - 1) finishGroup()
    }
  }
  finishGroup()
  return rows
}

export function getSourceDiff(before: string, after: string) {
  const oldDoc = Text.of(before.split('\n'))
  const newDoc = Text.of(after.split('\n'))
  const chunks = Chunk.build(oldDoc, newDoc, diffBudget)
  const context = 3
  const blocks: { rows: TextDiffRow[]; omitted: number; omittedRows: TextDiffRow[]; omittedAfter?: number; omittedAfterRows?: TextDiffRow[] }[] = []
  let oldLine = 1
  let newLine = 1
  let rows: TextDiffRow[] = []

  function appendContext(count: number) {
    for (let index = 0; index < count; index += 1) {
      rows.push({ beforeLine: oldLine++, afterLine: newLine, pieces: [{ kind: 'context', text: newDoc.line(newLine++).text }] })
    }
  }

  for (const chunk of chunks) {
    const start = newDoc.lineAt(chunk.fromB).number
    const gap = start - newLine
    if (!blocks.length || gap > context * 2) {
      if (blocks.length) appendContext(context)
      const skipped = Math.max(0, start - newLine - context)
      const omittedRows: TextDiffRow[] = []
      for (let index = 0; index < skipped; index += 1) {
        omittedRows.push({
          beforeLine: oldLine + index,
          afterLine: newLine + index,
          pieces: [{ kind: 'context', text: newDoc.line(newLine + index).text }],
        })
      }
      oldLine += skipped
      newLine += skipped
      rows = []
      blocks.push({ rows, omitted: skipped, omittedRows })
    }
    appendContext(start - newLine)

    for (const [doc, from, to, kind] of [
      [oldDoc, chunk.fromA, chunk.toA, 'removed'],
      [newDoc, chunk.fromB, chunk.toB, 'added'],
    ] as const) {
      const old = kind === 'removed'
      let firstChange = 0
      for (let pos = from; pos < to;) {
        const line = doc.lineAt(pos)
        const pieces: TextDiffPiece[] = []
        let cursor = line.from
        for (let index = firstChange; index < chunk.changes.length; index += 1) {
          const change = chunk.changes[index]!
          const changeStart = from + (old ? change.fromA : change.fromB)
          const changeEnd = from + (old ? change.toA : change.toB)
          if (changeEnd <= line.from) {
            firstChange = index + 1
            continue
          }
          if (changeStart >= line.to) break
          const start = Math.max(line.from, changeStart)
          const end = Math.min(line.to, changeEnd)
          if (start >= end) continue
          if (cursor < start) pieces.push({ kind: 'context', text: doc.sliceString(cursor, start) })
          pieces.push({ kind, text: doc.sliceString(start, end) })
          cursor = end
        }
        if (cursor < line.to) pieces.push({ kind: 'context', text: doc.sliceString(cursor, line.to) })
        if (old) rows.push({ pieces, wholeLine: kind, beforeLine: oldLine++ })
        else rows.push({ pieces, wholeLine: kind, afterLine: newLine++ })
        pos = line.to + 1
      }
    }
  }
  if (blocks.length) {
    appendContext(Math.min(context, oldDoc.lines - oldLine + 1, newDoc.lines - newLine + 1))
    const remaining = Math.min(oldDoc.lines - oldLine + 1, newDoc.lines - newLine + 1)
    if (remaining > 0) {
      const omittedAfterRows: TextDiffRow[] = []
      for (let index = 0; index < remaining; index += 1) {
        omittedAfterRows.push({
          beforeLine: oldLine + index,
          afterLine: newLine + index,
          pieces: [{ kind: 'context', text: newDoc.line(newLine + index).text }],
        })
      }
      const lastBlock = blocks[blocks.length - 1]!
      lastBlock.omittedAfter = remaining
      lastBlock.omittedAfterRows = omittedAfterRows
    }
  }
  return blocks
}
