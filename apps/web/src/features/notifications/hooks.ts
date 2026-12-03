import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'

import type { NotificationPage, NotificationTarget, NotificationUnreadSummary } from '@bookdock/shared'

import { apiDelete, apiGet, apiPut } from '@/api/client'
import { useAuthStore } from '@/stores/auth.store'

export function useUnreadNotifications() {
  const user = useAuthStore((state) => state.user)
  return useQuery({
    queryKey: ['notifications', user?.id, 'unread'],
    queryFn: ({ signal }) => apiGet<{ data: NotificationUnreadSummary }>('/notifications/unread', { signal, priority: 'background' }),
    enabled: Boolean(user), staleTime: 10_000, refetchInterval: 30_000, refetchOnWindowFocus: true,
  })
}

export function useNotifications(page: number) {
  const user = useAuthStore((state) => state.user)
  return useQuery({
    queryKey: ['notifications', user?.id, 'page', page],
    queryFn: ({ signal }) => apiGet<{ data: NotificationPage }>(`/notifications?page=${page}`, { signal, priority: 'interactive' }),
    enabled: Boolean(user), staleTime: 30_000,
  })
}

export function useInfiniteNotifications(unreadOnly: boolean, enabled = true) {
  const user = useAuthStore((state) => state.user)
  return useInfiniteQuery({
    queryKey: ['notifications', user?.id, 'drawer', unreadOnly],
    queryFn: ({ pageParam, signal }) => apiGet<{ data: NotificationPage }>(`/notifications?page=${pageParam}${unreadOnly ? '&unread=true' : ''}`, { signal, priority: 'interactive' }),
    initialPageParam: 1,
    getNextPageParam: (lastPage) => lastPage.data.hasMore ? lastPage.data.page + 1 : undefined,
    enabled: Boolean(user && enabled), staleTime: 30_000,
  })
}

export function useNotificationTarget(id?: string) {
  const user = useAuthStore((state) => state.user)
  return useQuery({
    queryKey: ['notifications', user?.id, 'target', id],
    queryFn: ({ signal }) => apiGet<{ data: NotificationTarget }>(`/notifications/${encodeURIComponent(id!)}/target`, { signal, priority: 'interactive' }),
    enabled: Boolean(user && id), staleTime: 60_000,
  })
}

export function useNotificationRead() {
  const client = useQueryClient()
  const user = useAuthStore((state) => state.user)
  return useMutation({
    mutationFn: (input: { id: string; read: boolean } | { all: true }) => 'all' in input
      ? apiPut('/notifications/read-all', {})
      : apiPut(`/notifications/${encodeURIComponent(input.id)}/read`, { read: input.read }),
    onSettled: (_data, _error, input) => {
      if ('all' in input) {
        client.invalidateQueries({ queryKey: ['notifications', user?.id] })
        return
      }
      client.invalidateQueries({ queryKey: ['notifications', user?.id, 'unread'] })
      client.invalidateQueries({ queryKey: ['notifications', user?.id, 'page'] })
      client.invalidateQueries({ queryKey: ['notifications', user?.id, 'drawer'] })
    },
  })
}

export function useNotificationDelete() {
  const client = useQueryClient()
  const user = useAuthStore((state) => state.user)
  return useMutation({
    mutationFn: (id: string) => apiDelete(`/notifications/${encodeURIComponent(id)}`),
    onSettled: () => {
      client.invalidateQueries({ queryKey: ['notifications', user?.id, 'unread'] })
      client.invalidateQueries({ queryKey: ['notifications', user?.id, 'page'] })
      client.invalidateQueries({ queryKey: ['notifications', user?.id, 'drawer'] })
    },
  })
}
