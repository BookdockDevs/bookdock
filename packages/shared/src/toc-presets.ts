import type { TocRulePattern } from './domain'

export interface SeedTocRule {
  seedKey: string
  name: string
  patterns: TocRulePattern[]
}

/**
 * Built-in presets installed once per user on first access. The single-regex
 * patterns are merged into our multi-level presets. The hierarchy preset is
 * first so volume/chapter recognition has priority; the scanner
 * compacts levels that are not observed in the current book.
 */
const DEFAULT_SEED_ORDER = ['toc.zh-hierarchy', 'toc.numeric', 'toc.en']
const ZH_HIERARCHY_NAME = '中文网文（卷·章）'
const ZH_VOLUME_REGEX = '^[ \\t　]{0,4}(?:【|\\[|〖)?(?:第\\s{0,4}[\\d〇零一二两三四五六七八九十百千万壹贰叁肆伍陆柒捌玖拾佰仟]+?\\s{0,4}(?:卷|部(?![分是门落赛游]))|(?<!（)卷\\s{0,4}[\\d〇零一二两三四五六七八九十百千万壹贰叁肆伍陆柒捌玖拾佰仟]+|[上中下][部卷]|终卷|最终卷)(?:】|\\]|〗)?(?:[\\s:：、_—\\-].{0,30}|[^\\n。，；]{0,30})$'
const ZH_CHAPTER_REGEX = '^[ \\t　]{0,4}(?:【|\\[|〖)?(?:[引楔]子|[引序前]言|自序|序文|序章|正文(?!完|结)|[末终]章|大结局|后记|尾声|番外|外[篇传]|后篇|扉页|.{0,4}感言|第\\s{0,4}[\\d〇零一二两三四五六七八九十百千万壹贰叁肆伍陆柒捌玖拾佰仟]+?\\s{0,4}(?:章|回(?![合来事去])|节(?!课)|篇(?!张)|话|集(?![合和])))(?:】|\\]|〗)?(?:[\\s:：、_—\\-].{0,35}|[^\\n。，；]{0,35})$'

const ZH_HIERARCHY_PATTERNS: TocRulePattern[] = [
  { level: 1, regex: ZH_VOLUME_REGEX, replacement: null, enabled: true },
  { level: 2, regex: ZH_CHAPTER_REGEX, replacement: null, enabled: true },
]

export const SEED_TOC_RULES: SeedTocRule[] = [
  {
    seedKey: 'toc.zh-hierarchy',
    name: ZH_HIERARCHY_NAME,
    patterns: ZH_HIERARCHY_PATTERNS,
  },
  {
    seedKey: 'toc.en',
    name: 'English Chapter/Section/Part',
    patterns: [
      {
        level: 1,
        regex: '^[ \\t　]{0,4}(?:[Cc]hapter|[Ss]ection|[Pp]art|ＰＡＲＴ|[Nn][oO][.、]|[Ee]pisode)\\s{0,4}\\d{1,4}.{0,30}$',
        replacement: null,
        enabled: true,
      },
    ],
  },
  {
    seedKey: 'toc.numeric',
    name: '数字/大写数字 分隔符 标题',
    patterns: [
      {
        level: 1,
        regex: '^[ \\t　]{0,4}(?:\\d{1,5}[:：,.， 、_—\\-]|[〇零一二两三四五六七八九十百千万壹贰叁肆伍陆柒捌玖拾佰仟]{1,8}章?[ 、_—\\-]).{1,30}$',
        replacement: null,
        enabled: true,
      },
    ],
  },
].sort((a, b) => DEFAULT_SEED_ORDER.indexOf(a.seedKey) - DEFAULT_SEED_ORDER.indexOf(b.seedKey))
