import { readFileSync } from 'node:fs'

const tag = process.argv[2] ?? ''
const version = /^ios-v((?:0|[1-9]\d*)\.(?:0|[1-9]\d*)\.(?:0|[1-9]\d*))$/.exec(tag)?.[1]
if (!version) throw new Error(`Unsupported iOS release tag: ${tag}`)

const config = readFileSync(new URL('../apps/ios/BookDock/ReleaseVersion.xcconfig', import.meta.url), 'utf8')
const configuredVersion = /^MARKETING_VERSION\s*=\s*(\S+)[ \t]*$/m.exec(config)?.[1]
if (configuredVersion !== version) {
  throw new Error(`iOS release tag ${tag} does not match MARKETING_VERSION ${configuredVersion ?? '(missing)'}`)
}

const changelog = readFileSync(new URL('../apps/ios/CHANGELOG.md', import.meta.url), 'utf8').replaceAll('\r\n', '\n')
const section = changelog.split(/^## /m).find(block => block.startsWith(`[${version}]\n`))
if (!section) throw new Error(`Missing iOS changelog section for ${tag}`)

const [, english, chinese] = /^### English[ \t]*\n([\s\S]*?)^### 中文[ \t]*\n([\s\S]*)/m.exec(section) ?? []
if (!english?.trim() || !chinese?.trim()) {
  throw new Error(`Missing English or Chinese iOS release notes for ${tag}`)
}

process.stdout.write(`## English\n\n${english.trim()}\n\n## 中文\n\n${chinese.trim()}\n`)
