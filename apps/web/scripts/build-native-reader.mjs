import { copyFile, mkdir, writeFile } from 'node:fs/promises'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

import { build } from 'esbuild'

const outfile = process.argv[2]
const depfile = process.argv[3]
if (!outfile) throw new Error('Expected an output path for the native reader bundle')

const options = {
  bundle: true,
  alias: { '@': fileURLToPath(new URL('../src', import.meta.url)) },
  platform: 'browser',
  target: 'safari15',
  legalComments: 'eof',
  minify: true,
  metafile: Boolean(depfile),
}

const copiedFiles = [
  [fileURLToPath(new URL('../../../LICENSE', import.meta.url)), 'BookDock-LICENSE.txt'],
  [fileURLToPath(new URL('../../../packages/shared/src/reading-sync-failures.json', import.meta.url)), 'reading-sync-failures.json'],
  [fileURLToPath(new URL('../../../packages/shared/src/builtin-font-downloads.json', import.meta.url)), 'builtin-font-downloads.json'],
]

await mkdir(dirname(outfile), { recursive: true })
const results = await Promise.all([
  build({ ...options, entryPoints: [fileURLToPath(new URL('../../../packages/shared/src/native-ai.ts', import.meta.url))],
    outfile: join(dirname(outfile), 'native-ai.js'), format: 'iife', globalName: 'BookDockAI' }),
  build({ ...options, entryPoints: [fileURLToPath(new URL('../src/reader-core/native-dictionary.ts', import.meta.url))],
    outfile: join(dirname(outfile), 'native-dictionary.js'), format: 'iife', globalName: 'BookDockDictionary' }),
  build({ ...options, entryPoints: [fileURLToPath(new URL('../src/reader-core/native.ts', import.meta.url))], outfile, format: 'esm' }),
  build({ ...options, entryPoints: [fileURLToPath(new URL('../src/reader-core/native-theme-package.ts', import.meta.url))],
    outfile: join(dirname(outfile), 'native-theme-package.js'), format: 'iife', globalName: 'BookDockThemePackage' }),
  build({ ...options, entryPoints: [fileURLToPath(new URL('../src/reader-core/native-catalog.ts', import.meta.url))],
    outfile: join(dirname(outfile), 'native-catalog.js'), format: 'iife', globalName: 'BookDockCatalog' }),
  build({ ...options, entryPoints: [fileURLToPath(new URL('../../../packages/shared/src/metadata-sources/native.ts', import.meta.url))],
    outfile: join(dirname(outfile), 'native-metadata.js'), format: 'iife', globalName: 'BookDockMetadataSources' }),
  build({ ...options, entryPoints: [fileURLToPath(new URL('../src/reader-core/native-reading-import.ts', import.meta.url))],
    outfile: join(dirname(outfile), 'native-reading-import.js'), format: 'iife', globalName: 'BookDockReadingImport' }),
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
  ...copiedFiles.map(([src, name]) => copyFile(src, join(dirname(outfile), name))),
])

if (depfile) {
  const inputs = new Set([fileURLToPath(import.meta.url), ...copiedFiles.map(([src]) => src)])
  for (const result of results) {
    if (result && typeof result === 'object' && 'metafile' in result && result.metafile) {
      for (const file of Object.keys(result.metafile.inputs)) inputs.add(resolve(file))
    }
  }
  const escape = (p) => p.replace(/ /g, '\\ ')
  await mkdir(dirname(depfile), { recursive: true })
  await writeFile(depfile, `${escape(resolve(outfile))}: ${[...inputs].sort().map(escape).join(' ')}\n`)
}
