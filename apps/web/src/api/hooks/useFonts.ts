import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'

import type { FontListItem, FontScope } from '@bookdock/shared'

import { downloadBlob, timestampSuffix } from '@/lib/download'
import { getAuthSessionRevision, useAuthStore } from '@/stores/auth.store'

import { apiDelete, apiGet, apiPatch, apiPostBlob, apiUpload } from '../client'

const FONTS_KEY = ['fonts'] as const

export function useFonts(enabled = true, getOpeningFonts?: (signal: AbortSignal) => Promise<FontListItem[] | undefined>) {
  const user = useAuthStore((state) => state.user)
  const revision = getAuthSessionRevision()
  return useQuery({
    queryKey: [...FONTS_KEY, user?.id ?? null, revision],
    networkMode: getOpeningFonts ? 'always' : 'online',
    queryFn: async ({ signal }) => {
      if (getAuthSessionRevision() !== revision) throw new DOMException('Font account changed', 'AbortError')
      const openingFonts = await getOpeningFonts?.(signal).catch(() => undefined)
      signal.throwIfAborted()
      if (getAuthSessionRevision() !== revision) throw new DOMException('Font account changed', 'AbortError')
      const result = openingFonts ? { data: openingFonts } : await apiGet<{ data: FontListItem[] }>('/fonts', signal)
      if (getAuthSessionRevision() !== revision) throw new DOMException('Font account changed', 'AbortError')
      return result
    },
    staleTime: 5 * 60 * 1000,
    enabled,
  })
}

export function useUploadFont() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (arg: File | { file: File; onProgress?: (percent: number) => void }) => {
      const file = arg instanceof File ? arg : arg.file
      const onProgress = arg instanceof File ? undefined : arg.onProgress
      return apiUpload<{ data: FontListItem }>('/fonts', file, 'POST', { onProgress })
    },
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: FONTS_KEY })
      void queryClient.invalidateQueries({ queryKey: ['storage-backend'] })
    },
  })
}

export function useDeleteFont() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (id: string) => apiDelete(`/fonts/${id}`),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: FONTS_KEY })
      void queryClient.invalidateQueries({ queryKey: ['storage-backend'] })
    },
  })
}

export function useUpdateFontScope() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: ({ id, scope }: { id: string; scope: FontScope }) =>
      apiPatch<{ data: FontListItem }>(`/fonts/${id}/scope`, { scope }),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: FONTS_KEY })
    },
  })
}

export function triggerFontDownload(id: string, fileName: string): void {
  const anchor = document.createElement('a')
  anchor.href = `/api/v1/fonts/${encodeURIComponent(id)}/file?download=1`
  anchor.download = fileName
  document.body.appendChild(anchor)
  anchor.click()
  anchor.remove()
}

export async function exportFontsZip(ids: string[]): Promise<void> {
  const blob = await apiPostBlob('/fonts/export', { ids })
  downloadBlob(`bookdock-fonts-${timestampSuffix()}.zip`, blob)
}
