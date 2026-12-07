import { describe, it, expect } from 'vitest'
import { isSignedOutPath } from '../lib/api'

describe('isSignedOutPath', () => {
  it('keeps the user guide and sign-in pages open without a session', () => {
    expect(isSignedOutPath('/login')).toBe(true)
    expect(isSignedOutPath('/reset-password')).toBe(true)
    expect(isSignedOutPath('/guide')).toBe(true)
    expect(isSignedOutPath('/guide/daily-login')).toBe(true)
  })

  it('sends everything else to sign in', () => {
    expect(isSignedOutPath('/')).toBe(false)
    expect(isSignedOutPath('/positions')).toBe(false)
    expect(isSignedOutPath('/guidebook')).toBe(false)
  })
})
