import { existsSync } from 'node:fs'
import { Worker } from 'node:worker_threads'

import { prepareDictionaryRequest, type DictionaryExtract, type DictionaryRule, type DictionaryRuleResult } from '@bookdock/shared'

import { AppError } from '../../middleware/error'
import { requestDictionary } from './dictionary-request'

let active = 0
const windows = new Map<string, { until: number; count: number }>()

function extractResponse(body: string, extract: DictionaryExtract): Promise<string> {
  const bundle = new URL('./dictionary-extract.worker.mjs', import.meta.url)
  const worker = new Worker(existsSync(bundle) ? bundle : new URL('./dictionary-extract.worker.bootstrap.mjs', import.meta.url), {
    workerData: { body, extract },
    resourceLimits: { maxOldGenerationSizeMb: 96, maxYoungGenerationSizeMb: 16 },
  })
  return new Promise<string>((resolve, reject) => {
    const fail = () => reject(new AppError('DICTIONARY_EXTRACTION_FAILED'))
    const timer = setTimeout(fail, 3000)
    worker.once('message', resolve)
    worker.once('error', fail)
    worker.once('exit', () => { clearTimeout(timer); fail() })
  }).finally(() => { void worker.terminate() })
}

export async function executeRule(userId: string, rule: DictionaryRule, query: string, signal?: AbortSignal): Promise<DictionaryRuleResult> {
  const plan = prepareDictionaryRequest(rule, query)
  if (plan.mode === 'external') return plan

  const now = Date.now()
  for (const [id, window] of windows) if (window.until <= now) windows.delete(id)
  const quota = windows.get(userId) ?? { until: now + 60_000, count: 0 }
  if (active >= 4 || quota.count >= 30) throw new AppError('DICTIONARY_BUSY')
  quota.count++
  windows.set(userId, quota)
  active++
  try {
    const response = await requestDictionary(new URL(plan.url), plan.request, plan.body, signal)
    const html = await extractResponse(response, plan.extract)
    return { mode: 'inline', query, status: html ? 'matched' : 'unmatched', html, externalUrl: plan.externalUrl }
  } finally {
    active--
  }
}
