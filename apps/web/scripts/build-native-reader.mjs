import { copyFile, mkdir, writeFile } from 'node:fs/promises'
import { createRequire } from 'node:module'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

import { build } from 'esbuild'

const args = process.argv.slice(2)
const shellPlatform = args.find(arg => arg.startsWith('--shell-platform='))?.slice('--shell-platform='.length)
const [outfile, depfile] = args.filter(arg => !arg.startsWith('--'))
if (!outfile) throw new Error('Expected an output path for the native reader bundle')
const shellEntries = {
  android: fileURLToPath(new URL('../src/reader-host/android-entry.js', import.meta.url)),
  ios: fileURLToPath(new URL('../src/reader-host/ios-entry.js', import.meta.url)),
}
if (shellPlatform !== undefined && !(shellPlatform in shellEntries)) {
  throw new Error(`Unknown shell platform: ${shellPlatform}`)
}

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

const serverRequire = createRequire(new URL('../../server/package.json', import.meta.url))
const quickJS = serverRequire.resolve('quickjs-emscripten-core')
const quickJSVariant = dirname(serverRequire.resolve('@jitl/quickjs-wasmfile-release-sync/package.json'))
const quickJSWasm = serverRequire.resolve('@jitl/quickjs-wasmfile-release-sync/wasm')
const nativePersonalSource = {
  name: 'native-personal-source',
  setup(builder) {
    builder.onResolve({ filter: /^(quickjs-emscripten|\.\.\/\.\.\/middleware\/error|bookdock-personal-wasm)$/ }, ({ path }) => {
      if (path === 'bookdock-personal-wasm') return { path: quickJSWasm }
      return { path, namespace: 'native-personal-source' }
    })
    builder.onLoad({ filter: /.*/, namespace: 'native-personal-source' }, ({ path }) => ({
      contents: path === 'quickjs-emscripten' ? `
        import { newQuickJSWASMModuleFromVariant, newVariant } from ${JSON.stringify(join(dirname(quickJS), 'index.mjs'))}
        import variant from ${JSON.stringify(join(quickJSVariant, 'dist/index.mjs'))}
        import wasm from 'bookdock-personal-wasm'
        let module
        export const getQuickJS = () => module ??= newQuickJSWASMModuleFromVariant(newVariant(variant, { wasmBinary: wasm.buffer }))
        export const shouldInterruptAfterDeadline = (deadline) => () => Date.now() > deadline
      ` : 'export class AppError extends Error { constructor(code, message) { super(message ?? code) } }',
      resolveDir: dirname(quickJS),
    }))
  },
}

await mkdir(dirname(outfile), { recursive: true })
const results = await Promise.all([
  build({ ...options, entryPoints: [fileURLToPath(new URL('../../../packages/shared/src/native-domain.ts', import.meta.url))],
    outfile: join(dirname(outfile), 'native-domain.js'), format: 'iife', globalName: 'BookDockDomain' }),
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
  build({ ...options,
    entryPoints: [fileURLToPath(new URL('../src/reader-core/native-personal-source.ts', import.meta.url))],
    outfile: join(dirname(outfile), 'native-personal-source.js'), format: 'iife', globalName: 'BookDockPersonalSource',
    plugins: [nativePersonalSource], loader: { '.wasm': 'binary' },
    define: { 'import.meta.url': '"https://bookdock.invalid/native-personal-source.js"' } }),
  build({ ...options, entryPoints: [fileURLToPath(new URL('../src/reader-core/native-reading-import.ts', import.meta.url))],
    outfile: join(dirname(outfile), 'native-reading-import.js'), format: 'iife', globalName: 'BookDockReadingImport' }),
  build({ ...options, entryPoints: [fileURLToPath(new URL('../src/reader-core/native-book-export.ts', import.meta.url))],
    outfile: join(dirname(outfile), 'native-book-export.js'), format: 'iife', globalName: 'BookDockBookExport' }),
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
  ...(shellPlatform ? [build({
    ...options,
    entryPoints: [shellEntries[shellPlatform]],
    outfile: join(dirname(outfile), 'reader.js'),
    format: 'esm',
    external: ['./reader-core.js', './foliate-js/*'],
  })] : []),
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
