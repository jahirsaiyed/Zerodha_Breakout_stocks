import axios from 'axios'

const api = axios.create({
  baseURL: '/api',
  withCredentials: true,
})

/** Pages that work without signing in: a 401 there must not bounce the user to /login. */
const SIGNED_OUT_PATHS = new Set(['/login', '/forgot-password', '/reset-password', '/zerodha/quick-connect'])

/** True for pages anyone may open: the sign-in pages and the public user guide. */
export function isSignedOutPath(path: string): boolean {
  return SIGNED_OUT_PATHS.has(path) || path === '/guide' || path.startsWith('/guide/')
}

api.interceptors.response.use(
  (res) => res,
  (error) => {
    if (error.response?.status === 401 && !isSignedOutPath(window.location.pathname)) {
      window.location.href = '/login'
    }
    return Promise.reject(error)
  }
)

export default api
