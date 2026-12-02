import { describe, it, expect, vi, beforeEach } from 'vitest'
import { render, screen, fireEvent } from '@testing-library/react'

import i18n from '../i18n/i18n'
import InstanceSettingsSection from '../features/settings/components/InstanceSettingsSection'
import * as authHooks from '../features/auth/hooks'

vi.mock('../features/auth/hooks', () => ({
  useInstanceInfo: vi.fn(),
  useUpdateInstance: vi.fn(),
}))

function mockSection(instance: Record<string, unknown>, mutate = vi.fn()) {
  ;(authHooks.useInstanceInfo as ReturnType<typeof vi.fn>).mockReturnValue({
    data: { data: instance },
    isError: false,
    isFetching: false,
    refetch: vi.fn(),
  })
  ;(authHooks.useUpdateInstance as ReturnType<typeof vi.fn>).mockReturnValue({ mutate, isPending: false })
  return mutate
}

beforeEach(async () => {
  vi.clearAllMocks()
  await i18n.changeLanguage('zh-CN')
})

describe('InstanceSettingsSection', () => {

  it('toggles the member resource-upload permission independently', () => {
    const mutate = mockSection({ allowRegistration: false, allowGuestAccess: false, allowUserUpload: true, allowUserResourceUpload: false })

    render(<InstanceSettingsSection />)
    fireEvent.click(screen.getByRole('checkbox', { name: '上传阅读资源' }))
    fireEvent.click(screen.getByRole('checkbox', { name: '上传书籍' }))

    expect(mutate).toHaveBeenCalledWith({ allowUserResourceUpload: true }, expect.anything())
    expect(mutate).toHaveBeenCalledWith({ allowUserUpload: false }, expect.anything())
    expect(mutate).toHaveBeenCalledTimes(2)
  })

  it('updates each member permission independently through the instance endpoint', () => {
    const mutate = mockSection({ allowRegistration: false, allowGuestAccess: false, allowUserCreateLibrary: true, allowUserUpload: true })

    render(<InstanceSettingsSection />)
    fireEvent.click(screen.getByRole('checkbox', { name: '创建书库' }))
    fireEvent.click(screen.getByRole('checkbox', { name: '上传书籍' }))

    expect(mutate).toHaveBeenCalledWith({ allowUserCreateLibrary: false }, expect.anything())
    expect(mutate).toHaveBeenCalledWith({ allowUserUpload: false }, expect.anything())
    expect(mutate).toHaveBeenCalledTimes(2)
  })

  it('updates guest access independently', () => {
    const mutate = mockSection({ allowGuestAccess: false })

    render(<InstanceSettingsSection />)
    fireEvent.click(screen.getByRole('switch', { name: '游客访问' }))

    expect(mutate).toHaveBeenCalledExactlyOnceWith({ allowGuestAccess: true }, expect.anything())
  })

  it('disables access and permission controls while saving', () => {
    const mutate = mockSection({ registrationMode: 'closed', allowGuestAccess: false })
    vi.mocked(authHooks.useUpdateInstance).mockReturnValue({ mutate, isPending: true } as unknown as ReturnType<typeof authHooks.useUpdateInstance>)

    render(<InstanceSettingsSection />)
    const upload = screen.getByRole('checkbox', { name: '上传书籍' })
    const createLibrary = screen.getByRole('checkbox', { name: '创建书库' })
    expect(upload).toBeDisabled()
    expect(createLibrary).toBeDisabled()
    expect(screen.getByRole('switch', { name: '游客访问' })).toBeDisabled()
    expect(screen.getByRole('radio', { name: '仅邀请码' })).toBeDisabled()
    fireEvent.click(upload)
    fireEvent.click(createLibrary)
    expect(mutate).not.toHaveBeenCalled()
  })

  it('updates registrationMode via the 3-state selector', () => {
    const mutate = mockSection({ registrationMode: 'closed', allowRegistration: false, allowGuestAccess: false })

    render(<InstanceSettingsSection />)
    fireEvent.click(screen.getByRole('radio', { name: '仅邀请码' }))
    expect(mutate).toHaveBeenCalledWith({ registrationMode: 'invite' }, expect.anything())
  })
})
