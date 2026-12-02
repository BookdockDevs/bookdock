import { fireEvent, render, screen } from '@testing-library/react'
import { beforeEach, describe, expect, it } from 'vitest'

import { useUiStore } from '@/stores/ui.store'
import StatsSettingsButton from '../StatsSettingsButton'

const translations: Record<string, string> = {
  'stats.settings': '阅读数据设置',
  'stats.bookSettings': '阅读计时设置',
  'stats.restoreDefaults': '恢复默认',
  'settings.restoreDefaults': '恢复默认',
  'settings.readingTimerAuto': '自动记录阅读时长',
  'settings.readingTimerAutoHint': '根据阅读与翻页行为无感自动统计有效时长',
  'settings.readingTimerManual': '显示手动计时按钮',
  'settings.readingTimerManualHint': '在阅读界面提供悬浮计时药丸，支持随时手动起止与暂停',
  'settings.readingTimerGrace': '暂存宽限',
  'settings.readingTimerGraceHint': '离开阅读页后会话挂起的保留时间，超时自动终止',
  'settings.readingTimerGrace1': '1 分钟',
  'settings.readingTimerGrace5': '5 分钟',
  'settings.readingTimerGrace10': '10 分钟',
  'settings.readingTimerGrace30': '30 分钟',
  'stats.moduleSettings': '数据模块',
  'stats.moduleSettingsHint': '调整总览页模块显示与顺序',
  'stats.hideModule': '隐藏',
  'stats.showModule': '显示',
  'stats.dragModule': '拖拽排序',
  'stats.modules.summary': '数据总览',
  'stats.modules.trend': '阅读趋势',
  'stats.modules.hours': '时间分布图',
  'stats.modules.categories': '书籍分类',
  'stats.modules.tags': '书籍标签',
  'stats.modules.books': '阅读的书籍',
}

vi.mock('@/hooks/useTranslation', () => ({
  useTranslation: () => (key: string) => translations[key] ?? key,
}))

describe('StatsSettingsButton', () => {
  beforeEach(() => {
    useUiStore.setState({
      readingTimerMode: 'auto',
      manualTimerGraceMinutes: 5,
    })
  })

  it('updates the shared grace when automatic capture is enabled', () => {
    useUiStore.setState({
      readingTimerMode: 'auto',
      manualTimerGraceMinutes: 5,
    })

    render(<StatsSettingsButton />)
    fireEvent.click(screen.getByRole('button', { name: '阅读数据设置' }))

    const tenMinBtn = screen.getByRole('button', { name: '10 分钟' })
    fireEvent.click(tenMinBtn)

    expect(useUiStore.getState().manualTimerGraceMinutes).toBe(10)
  })
})
