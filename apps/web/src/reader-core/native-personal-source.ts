import { personalMetadataCandidateSchema, personalMetadataFieldsSchema, personalMetadataSourceManifestSchema, parsePersonalProvider, personalSourceDetailResult, personalSourceSearchResult } from '@bookdock/shared'

import { personalSourceHasDetail, runPersonalSource } from '../../../server/src/modules/integrations/personal-source-runtime'

export async function inspect(manifest: string, entry: string) {
  const parsed = personalMetadataSourceManifestSchema.parse(JSON.parse(manifest))
  return { manifest: parsed, hasDetail: await personalSourceHasDetail(entry) }
}

export async function run(source: string, operation: 'search' | 'getDetail', argument: string,
  variables: Record<string, string>, provider: string, repository: string) {
  const host = window as unknown as { webkit: { messageHandlers: { personalSourceFetch: {
    postMessage: (request: unknown) => Promise<{ status: number; body: string }>
  } } } }
  const result = await runPersonalSource(source, operation, argument, {
    variables,
    fetch: (url, init) => host.webkit.messageHandlers.personalSourceFetch.postMessage({ url, init }),
  })
  const sourceId = parsePersonalProvider(provider)
  if (!sourceId) throw new Error('Invalid metadata provider')
  if (operation === 'search') {
    return personalMetadataCandidateSchema.array().parse(result)
      .map((candidate) => personalSourceSearchResult(`personal:${sourceId}`, repository, candidate))
  }
  const fields = personalSourceDetailResult(personalMetadataFieldsSchema.parse(result ?? {}))
  return { ...fields, provider, id: argument, title: fields.title ?? '', authors: fields.authors ?? [], sourceUrl: fields.sourceUrl ?? '' }
}
