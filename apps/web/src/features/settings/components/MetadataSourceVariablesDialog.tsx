import { useId, useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'

import type { PersonalMetadataSourceView, PersonalSourceVariablesRes } from '@bookdock/shared'

import { apiGet, apiPut } from '@/api/client'
import { Button } from '@/components/ui/Button'
import Modal from '@/components/ui/Modal'
import MetadataProviderIcon from '@/components/ui/MetadataProviderIcon'
import PasswordInput from '@/components/ui/PasswordInput'
import { useTranslation } from '@/hooks/useTranslation'
import { getUserErrorNotification } from '@/lib/error-message'
import { notify } from '@/lib/notifications'
import { useAuthStore } from '@/stores/auth.store'

import SettingsFormField from './SettingsFormField'

interface MetadataSourceVariablesDialogProps {
  source: PersonalMetadataSourceView
  onClose: () => void
}

const inputClassName = 'w-full rounded-xl border border-stone-200 bg-stone-50/60 px-3 py-2 text-sm text-stone-900 focus:border-stone-400 focus:bg-white focus:outline-none focus:ring-2 focus:ring-stone-400/10 dark:border-stone-700 dark:bg-stone-800/60 dark:text-stone-100 dark:focus:border-stone-500 dark:focus:bg-stone-900 dark:focus:ring-stone-500/20'

export default function MetadataSourceVariablesDialog({ source, onClose }: MetadataSourceVariablesDialogProps) {
  const _ = useTranslation()
  const formId = useId()
  const fieldIdPrefix = useId()
  const queryClient = useQueryClient()
  const userId = useAuthStore((state) => state.user?.id)
  const queryKey = ['personal-metadata-sources', userId, 'variables', source.sourceId]
  const query = useQuery({
    queryKey,
    queryFn: () => apiGet<{ data: PersonalSourceVariablesRes }>(`/integrations/personal-sources/${encodeURIComponent(source.sourceId)}/variables`),
  })

  const [edits, setEdits] = useState<Record<string, string>>({})

  const declarations = query.data?.data.variables ?? []
  const storedValues = query.data?.data.values ?? {}
  const savedSecrets = query.data?.data.secrets ?? {}

  const values = { ...storedValues, ...edits }
  const changes: Record<string, string | null> = {}
  for (const variable of declarations) {
    if (!Object.hasOwn(edits, variable.key)) continue
    const input = edits[variable.key]!.trim()
    if (variable.secret && !input) continue
    const stored = Object.hasOwn(storedValues, variable.key) ? storedValues[variable.key] : ''
    if (input !== stored) changes[variable.key] = input || null
  }

  const save = useMutation({
    mutationFn: () => apiPut<{ data: PersonalSourceVariablesRes }>(
      `/integrations/personal-sources/${encodeURIComponent(source.sourceId)}/variables`, { values: changes },
    ),
    onSuccess: (result) => {
      queryClient.setQueryData(queryKey, result)
      void queryClient.invalidateQueries({ queryKey: ['personal-metadata-sources', userId], exact: true })
      notify.success({ key: 'metadataLookup.variablesSaved' })
      onClose()
    },
    onError: (error) => {
      notify.error(getUserErrorNotification(error, 'metadataLookup.saveError'))
    },
  })

  return (
    <Modal
      title={
        <div className="flex items-center gap-2.5">
          <MetadataProviderIcon provider={`personal:${source.sourceId}`} label={source.name} size={22} />
          <span>{source.name}</span>
        </div>
      }
      onClose={() => { if (!save.isPending) onClose() }}
      size="sm"
      footer={
        <div className="flex w-full items-center justify-end gap-2">
          <Button variant="secondary" disabled={save.isPending} onClick={onClose}>
            {_('metadataLookup.cancel')}
          </Button>
          <Button type="submit" form={formId} disabled={save.isPending || !query.data || !Object.keys(changes).length}>
            {_('metadataLookup.save')}
          </Button>
        </div>
      }
    >
      {query.isError && !query.data ? (
        <div className="space-y-3">
          <div role="alert" className="rounded-xl border border-red-200 bg-red-50/60 p-3 text-xs text-red-600 dark:border-red-900/40 dark:bg-red-950/20 dark:text-red-400">
            {_('metadataLookup.variablesLoadError')}
          </div>
          <Button variant="secondary" size="sm" onClick={() => void query.refetch()}>
            {_('metadataLookup.retry')}
          </Button>
        </div>
      ) : query.isPending ? (
        <div className="space-y-4">
          <div className="h-[58px] animate-pulse rounded-xl bg-stone-100 dark:bg-stone-800" />
          <div className="h-[58px] animate-pulse rounded-xl bg-stone-100 dark:bg-stone-800" />
        </div>
      ) : (
        <form
          id={formId}
          className="space-y-4"
          onSubmit={(event) => {
            event.preventDefault()
            if (!save.isPending && query.data && Object.keys(changes).length > 0) save.mutate()
          }}
        >
          {declarations.map((variable) => {
            const fieldId = `${fieldIdPrefix}-${variable.key}`
            return (
              <SettingsFormField key={variable.key} label={variable.label} labelFor={fieldId} required={variable.required === true}>
                {variable.secret ? (
                  <PasswordInput
                    id={fieldId}
                    secret
                    disabled={save.isPending}
                    aria-label={variable.label}
                    autoComplete="off"
                    maxLength={2000}
                    hint={savedSecrets[variable.key] === true ? _('metadataLookup.secretSavedHint') : undefined}
                    value={Object.hasOwn(values, variable.key) ? values[variable.key] : ''}
                    onChange={(event) => setEdits((current) => ({ ...current, [variable.key]: event.target.value }))}
                    className={inputClassName}
                  />
                ) : (
                  <input
                    id={fieldId}
                    type="text"
                    disabled={save.isPending}
                    aria-label={variable.label}
                    autoComplete="off"
                    maxLength={2000}
                    value={Object.hasOwn(values, variable.key) ? values[variable.key] : ''}
                    onChange={(event) => setEdits((current) => ({ ...current, [variable.key]: event.target.value }))}
                    placeholder={variable.default}
                    className={inputClassName}
                  />
                )}
                {variable.description && (
                  <p className="mt-1 text-xs text-stone-400 dark:text-stone-500">{variable.description}</p>
                )}
              </SettingsFormField>
            )
          })}
        </form>
      )}
    </Modal>
  )
}
