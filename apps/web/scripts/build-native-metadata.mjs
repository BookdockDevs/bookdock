import { fileURLToPath } from 'node:url'

import { build } from 'esbuild'

const outfile = process.argv[2]
if (!outfile) throw new Error('Expected an output path for the native metadata bundle')

await build({
  entryPoints: [fileURLToPath(new URL('../../../packages/shared/src/metadata-sources/native.ts', import.meta.url))],
  outfile,
  bundle: true,
  format: 'iife',
  globalName: 'BookDockMetadataSources',
  platform: 'browser',
  target: 'safari17',
  legalComments: 'eof',
  minify: true,
})
