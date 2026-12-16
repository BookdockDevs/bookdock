import type { DictionaryExtract } from '@bookdock/shared'
import { extractDictionary } from '@bookdock/shared/dictionary-extract'

self.onmessage = ({ data }: MessageEvent<{ body: string; extract: DictionaryExtract }>) => {
  try {
    self.postMessage(extractDictionary(data.body, data.extract))
  } catch {
    self.postMessage(null)
  }
}
