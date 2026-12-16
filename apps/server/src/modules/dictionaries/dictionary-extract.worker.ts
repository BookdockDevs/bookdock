import { parentPort, workerData } from 'node:worker_threads'

import type { DictionaryExtract } from '@bookdock/shared'
import { extractDictionary } from '@bookdock/shared/dictionary-extract'

const { body, extract } = workerData as { body: string; extract: DictionaryExtract }
parentPort!.postMessage(extractDictionary(body, extract))
