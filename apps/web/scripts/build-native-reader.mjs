import { copyFile, mkdir } from 'node:fs/promises'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'

import { build } from 'esbuild'

const outfile = process.argv[2]
if (!outfile) throw new Error('Expected an output path for the native reader bundle')

const options = {
  bundle: true,
  alias: { '@': fileURLToPath(new URL('../src', import.meta.url)) },
  platform: 'browser',
  target: 'safari15',
  legalComments: 'eof',
  minify: true,
}

await mkdir(dirname(outfile), { recursive: true })
await Promise.all([
  copyFile(new URL('../../../LICENSE', import.meta.url), join(dirname(outfile), 'BookDock-LICENSE.txt')),
  copyFile(new URL('../../../packages/shared/src/reading-sync-failures.json', import.meta.url),
    join(dirname(outfile), 'reading-sync-failures.json')),
  copyFile(new URL('../../../packages/shared/src/builtin-font-downloads.json', import.meta.url),
    join(dirname(outfile), 'builtin-font-downloads.json')),
  build({ ...options, entryPoints: [fileURLToPath(new URL('../src/reader-core/native.ts', import.meta.url))], outfile, format: 'esm' }),
  build({ ...options, entryPoints: [fileURLToPath(new URL('../src/reader-core/native-theme-package.ts', import.meta.url))],
    outfile: join(dirname(outfile), 'native-theme-package.js'), format: 'iife', globalName: 'BookDockThemePackage' }),
  build({ ...options, entryPoints: [fileURLToPath(new URL('../src/reader-core/native-catalog.ts', import.meta.url))],
    outfile: join(dirname(outfile), 'native-catalog.js'), format: 'iife', globalName: 'BookDockCatalog' }),
  build({
    ...options,
    entryPoints: [fileURLToPath(new URL('../src/features/reader/lib/highlight.worker.ts', import.meta.url))],
    outfile: join(dirname(outfile), 'reader-highlight-worker.js'),
    format: 'iife',
  }),
  build({
    ...options,
    entryPoints: [fileURLToPath(new URL('../src/features/reader/lib/text-replacement.worker.ts', import.meta.url))],
    outfile: join(dirname(outfile), 'reader-replacement-worker.js'),
    format: 'iife',
  }),
])
