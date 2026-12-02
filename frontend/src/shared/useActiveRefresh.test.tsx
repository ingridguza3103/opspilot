import { act, cleanup, renderHook } from '@testing-library/react'
import { afterEach, expect, it, vi } from 'vitest'
import { useActiveRefresh } from './useActiveRefresh'

afterEach(() => { cleanup(); vi.useRealTimers(); vi.restoreAllMocks() })

it('pauses polling while hidden or idle and resumes after activity', () => {
  vi.useFakeTimers()
  const visibility = vi.spyOn(document, 'visibilityState', 'get').mockReturnValue('visible')
  const refresh = vi.fn()
  const { unmount } = renderHook(() => useActiveRefresh(refresh, 30000))
  act(() => vi.advanceTimersByTime(90000))
  expect(refresh).toHaveBeenCalledTimes(3)
  act(() => vi.advanceTimersByTime(60000))
  expect(refresh).toHaveBeenCalledTimes(3)
  visibility.mockReturnValue('hidden')
  act(() => { window.dispatchEvent(new Event('pointerdown')); vi.advanceTimersByTime(30000) })
  expect(refresh).toHaveBeenCalledTimes(3)
  visibility.mockReturnValue('visible')
  act(() => { window.dispatchEvent(new Event('focus')); vi.advanceTimersByTime(30000) })
  expect(refresh).toHaveBeenCalledTimes(4)
  unmount()
  act(() => vi.advanceTimersByTime(30000))
  expect(refresh).toHaveBeenCalledTimes(4)
})

it('does not poll when disabled', () => {
  vi.useFakeTimers()
  const refresh = vi.fn()
  renderHook(() => useActiveRefresh(refresh, 5000, false))
  act(() => vi.advanceTimersByTime(30000))
  expect(refresh).not.toHaveBeenCalled()
})
