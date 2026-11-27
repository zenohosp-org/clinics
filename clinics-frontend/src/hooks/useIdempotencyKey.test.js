import { describe, it, expect } from 'vitest'
import { createHash } from 'node:crypto'
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { renderHook, act } from '@testing-library/react'
import useIdempotencyKey, { newIdempotencyKey } from './useIdempotencyKey'

// Shared by every ZenoHosp frontend, byte-identical (canonical copy: ~/.zenohosp/shared/idempotency/).
const CANONICAL_SHA256 = '4e6f453cfb34ef8c5bf0f1ccdd2cacc06485852c975c256766bd8fcf7b0e5180'

describe('useIdempotencyKey', () => {
  it('matches the canonical copy', () => {
    const body = readFileSync(resolve(process.cwd(), 'src/hooks/useIdempotencyKey.js'))
    expect(createHash('sha256').update(body).digest('hex')).toBe(CANONICAL_SHA256)
  })

  it('keeps one key per attempt until the action succeeds', () => {
    const { result } = renderHook(() => useIdempotencyKey())
    const first = result.current.key()
    expect(first).toMatch(/^[A-Za-z0-9-]{16,128}$/)
    expect(result.current.key()).toBe(first)
    act(() => result.current.succeeded())
    expect(result.current.key()).not.toBe(first)
  })

  it('generates distinct keys', () => {
    expect(newIdempotencyKey()).not.toBe(newIdempotencyKey())
  })
})
