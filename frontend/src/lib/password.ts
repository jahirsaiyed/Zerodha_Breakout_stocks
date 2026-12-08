export const MIN_PASSWORD_LENGTH = 8

/** Why a new password can't be used yet, or null when it can. */
export function passwordProblem(password: string, confirm: string): string | null {
  if (password.length < MIN_PASSWORD_LENGTH) return `Use at least ${MIN_PASSWORD_LENGTH} characters.`
  if (password !== confirm) return "The two passwords don't match."
  return null
}

const GENERATED_LENGTH = 16
// No look-alike characters (0/O, 1/l/I), so the password can be read out or typed from a screen.
const ALPHABET = 'ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789!@#$%&*?'

/** A random password from the browser's cryptographic random source. */
export function generatePassword(length: number = GENERATED_LENGTH): string {
  const bytes = new Uint32Array(length)
  crypto.getRandomValues(bytes)
  return Array.from(bytes, b => ALPHABET[b % ALPHABET.length]).join('')
}
