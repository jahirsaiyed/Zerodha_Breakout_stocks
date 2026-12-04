import { useSyncExternalStore } from 'react'

const supported = () => typeof window !== 'undefined' && typeof window.matchMedia === 'function'

/** Whether a CSS media query matches, kept in sync as the window changes. False where matchMedia is missing. */
export function useMediaQuery(query: string): boolean {
  return useSyncExternalStore(
    onChange => {
      if (!supported()) return () => {}
      const mql = window.matchMedia(query)
      mql.addEventListener('change', onChange)
      return () => mql.removeEventListener('change', onChange)
    },
    () => supported() && window.matchMedia(query).matches,
    () => false,
  )
}

/** Phone-sized screens (below Tailwind's `sm` breakpoint), where wide tables become card lists. */
export const PHONE_QUERY = '(max-width: 639px)'
export const useIsPhone = (): boolean => useMediaQuery(PHONE_QUERY)
