export interface LastTextEdit {
  key: string
  rangeStart: number
  rangeEnd: number
}

const LARGE_EDIT_CHARS = 20

export function evaluateTextEditCoalesce(
  lastEdit: LastTextEdit | undefined,
  key: string,
  before: string,
  after: string,
): { coalesce: boolean; nextLastEdit: LastTextEdit | undefined } {
  let start = 0
  const minLen = Math.min(before.length, after.length)
  while (start < minLen && before.charCodeAt(start) === after.charCodeAt(start)) start += 1

  let beforeEnd = before.length
  let afterEnd = after.length
  while (
    beforeEnd > start
    && afterEnd > start
    && before.charCodeAt(beforeEnd - 1) === after.charCodeAt(afterEnd - 1)
  ) {
    beforeEnd -= 1
    afterEnd -= 1
  }

  const removedLen = beforeEnd - start
  const insertedLen = afterEnd - start
  const isLargeEdit = removedLen > LARGE_EDIT_CHARS || insertedLen > LARGE_EDIT_CHARS
  if (isLargeEdit) {
    return { coalesce: false, nextLastEdit: undefined }
  }

  const insertedNewline = after.slice(start, afterEnd).includes('\n')
  const isContiguous = Boolean(
    lastEdit
    && lastEdit.key === key
    && !insertedNewline
    && !before.slice(start, beforeEnd).includes('\n')
    && start <= lastEdit.rangeEnd
    && beforeEnd >= lastEdit.rangeStart,
  )

  if (isContiguous && lastEdit) {
    const rangeStart = Math.min(lastEdit.rangeStart, start)
    return {
      coalesce: true,
      nextLastEdit: {
        key,
        rangeStart,
        rangeEnd: Math.max(rangeStart, afterEnd),
      },
    }
  }

  return {
    coalesce: false,
    nextLastEdit: {
      key,
      rangeStart: insertedNewline ? afterEnd : start,
      rangeEnd: afterEnd,
    },
  }
}
