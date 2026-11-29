import type { MetadataProvider } from '../metadata-lookup'
import type { MetadataSourceModule } from './source-contract'

import { bangumiSource } from './bangumi'
import { doubanSource } from './douban'
import { googlebooksSource } from './googlebooks'
import { openlibrarySource } from './openlibrary'
import { qidianSource } from './qidian'
import { wereadSource } from './weread'

export type { MetadataSourceCandidate, MetadataSourceContext, MetadataSourceFetchInit, MetadataSourceFetchResult, MetadataSourceModule } from './source-contract'
export { isWeReadCover, wereadGateway } from './weread'
export { parseSourceJson, sourceText } from './source-contract'

export const builtInMetadataSources = {
  openlibrary: openlibrarySource,
  googlebooks: googlebooksSource,
  qidian: qidianSource,
  bangumi: bangumiSource,
  douban: doubanSource,
  weread: wereadSource,
} satisfies Record<MetadataProvider, MetadataSourceModule>
