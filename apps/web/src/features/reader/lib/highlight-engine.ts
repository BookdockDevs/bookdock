import { notify } from '@/lib/notifications'
import { HighlightEngine as CoreHighlightEngine } from '@/reader-core/highlight-engine'

export * from '@/reader-core/highlight-engine'

export class HighlightEngine extends CoreHighlightEngine {
  constructor() {
    super(
      () => new Worker(new URL('./highlight.worker.ts', import.meta.url), { type: 'module' }),
      () => { notify.info({ key: 'reader.highlightBudgetTruncated' }) },
    )
  }
}
