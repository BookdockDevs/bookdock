import failures from './reading-sync-failures.json'

export type ReadingSyncRejection = 'progressConflict' | 'revisionChanged' | 'permission' | 'rejected'

export function readingSyncRejection(status: number, code: string): ReadingSyncRejection | undefined {
  return ((failures.codes as Record<string, ReadingSyncRejection | undefined>)[code]
    ?? (failures.status as Record<string, ReadingSyncRejection | undefined>)[status])
}

export function isAppliedAnnotationDelete(status: number, code: string): boolean {
  return status === 404 && code === failures.deleteAlreadyApplied
}
