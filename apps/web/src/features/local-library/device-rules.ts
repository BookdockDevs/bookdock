import {
  normalizeTransferName, RULE_TRANSFER_MAX_BYTES, ruleBatchDeleteSchema, SEED_TOC_RULES,
  tocRuleCreateSchema, tocRuleUpdateSchema, tocTransferFileSchema,
  type TocRuleCreateReq, type TocRuleImportReq, type TocRuleRes, type TocRuleUpdateReq,
} from '@bookdock/shared'

import { localRecordId } from './id'

export type DeviceTocRule = TocRuleRes & { seedKey?: string }

export function checkTransfer(file: { rules: { name?: string | null }[] }, existing: (string | null | undefined)[]) {
  if (!file.rules.length) throw new Error('Empty rule transfer')
  if (new TextEncoder().encode(JSON.stringify(file)).length > RULE_TRANSFER_MAX_BYTES) throw new Error('Rule transfer too large')
  const names = new Set(existing.map(normalizeTransferName))
  for (const rule of file.rules) {
    const name = normalizeTransferName(rule.name)
    if (!name) continue
    if (names.has(name)) throw new Error('Duplicate rule name')
    names.add(name)
  }
}

function append(rows: DeviceTocRule[], input: TocRuleCreateReq, seedKey?: string) {
  const { name, enabled, patterns, availability } = tocRuleCreateSchema.parse(input)
  if (availability === 'instance') throw new Error('Device rules are private')
  const now = Date.now()
  const row: DeviceTocRule = {
    id: localRecordId(), name, enabled: enabled ?? true, patterns, sortOrder: rows.length, seedKey,
    builtIn: Boolean(seedKey), mine: true, availability: 'user', createdAt: now, updatedAt: now,
  }
  rows.push(row)
  return row
}

export function missingPresets(rows: DeviceTocRule[]) {
  return SEED_TOC_RULES.filter((seed) => !rows.some((row) => row.seedKey === seed.seedKey))
}

export function restorePresets(rows: DeviceTocRule[]) {
  return missingPresets(rows).map((seed) => append(rows, seed, seed.seedKey))
}

export const deviceTocChanges = {
  create: (body: TocRuleCreateReq) => (rows: DeviceTocRule[]) => append(rows, body),
  update: (id: string, body: TocRuleUpdateReq) => (rows: DeviceTocRule[]) => {
    const row = rows.find((item) => item.id === id)
    const patch = tocRuleUpdateSchema.parse(body)
    if (!row || patch.availability === 'instance') throw new Error('Device rule unavailable')
    return Object.assign(row, patch, { updatedAt: Date.now() })
  },
  import: (body: TocRuleImportReq) => (rows: DeviceTocRule[]) => {
    const file = tocTransferFileSchema.parse(body)
    checkTransfer(file, rows.map((row) => row.name))
    return file.rules.map((rule) => append(rows, {
      name: rule.name.trim(), enabled: false,
      patterns: rule.patterns.map((pattern) => ({ ...pattern, replacement: pattern.replacement ?? null })),
    }))
  },
  delete: (ids: string[]) => (rows: DeviceTocRule[]) => {
    const { ruleIds } = ruleBatchDeleteSchema.parse({ ruleIds: ids })
    const keep = rows.filter((row) => !ruleIds.includes(row.id))
    if (keep.length + ruleIds.length !== rows.length) throw new Error('Rule selection changed')
    rows.splice(0, rows.length, ...keep)
    return null
  },
  reorder: (ids: string[]) => (rows: DeviceTocRule[]) => {
    const order = new Map(ids.map((id, i) => [id, i]))
    if (order.size !== ids.length || ids.length !== rows.length || rows.some((row) => !order.has(row.id))) throw new Error('Rule selection changed')
    return rows.sort((a, b) => order.get(a.id)! - order.get(b.id)!)
  },
}
