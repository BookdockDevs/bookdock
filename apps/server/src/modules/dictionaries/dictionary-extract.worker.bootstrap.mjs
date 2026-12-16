import { register } from 'tsx/esm/api'

register()
await import('./dictionary-extract.worker.ts')
