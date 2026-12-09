import { useCallback, useMemo, useState } from 'react'
import type { ChangeEvent, FormEvent, ReactNode } from 'react'
import { useQuery, useMutation, useQueryClient } from '@tanstack/react-query'
import { Navigate } from 'react-router-dom'
import api from '../lib/api'
import type { AdminUser, HealthResponse } from '../lib/types'
import { Badge } from '../components/Badge'
import { ResetPasswordModal } from '../components/admin/ResetPasswordModal'
import { CustomizePanel } from '../components/CustomizePanel'
import { useAuth } from '../contexts/AuthContext'
import { loadColumnOrder, saveVisibleKeys } from '../lib/columnPrefs'
import {
  ADMIN_COLUMNS_STORAGE_KEY,
  ADMIN_COLUMN_LABELS,
  DEFAULT_ADMIN_COLUMNS,
  type AdminColumnKey,
} from '../lib/adminColumns'
import { NoticeBanner, apiError, type Notice } from '../components/ui/NoticeBanner'
import { PageHeader } from '../components/ui/PageHeader'
import { SummaryStrip } from '../components/ui/SummaryStrip'
import {
  BTN_PRIMARY, EMPTY, PAGE, ROW_BTN_DANGER, ROW_BTN_NEUTRAL, TABLE_WRAP, TD, TH, THEAD,
} from '../components/ui/styles'

const ADMIN_COLUMN_OPTIONS = DEFAULT_ADMIN_COLUMNS.map(key => ({ key, label: ADMIN_COLUMN_LABELS[key] }))
const EMPTY_FORM = { name: '', email: '', password: '', role: 'USER' }
const inputCls = 'w-full rounded-lg border border-gray-200 bg-surface px-3 py-2 text-sm focus:border-accent-400 focus:outline-none focus:ring-2 focus:ring-accent-100'
const ROW_BTN_ENABLE = 'rounded-md border border-gray-200 px-2.5 py-1 text-xs font-medium text-gray-500 transition-colors hover:border-emerald-200 hover:bg-emerald-50 hover:text-emerald-600'

const fmtDateTime = (iso: string) => new Date(iso).toLocaleString('en-IN', { dateStyle: 'short', timeStyle: 'short' })

export function AdminPage() {
  const { user } = useAuth()
  const isAdmin = user?.role === 'ADMIN'
  const qc = useQueryClient()
  const [showForm, setShowForm] = useState(false)
  const [form, setForm] = useState(EMPTY_FORM)
  const [formError, setFormError] = useState('')
  const [notice, setNotice] = useState<Notice | null>(null)
  const [resetTarget, setResetTarget] = useState<AdminUser | null>(null)
  const [columns, setColumnsState] = useState<AdminColumnKey[]>(() =>
    loadColumnOrder(ADMIN_COLUMNS_STORAGE_KEY, DEFAULT_ADMIN_COLUMNS, DEFAULT_ADMIN_COLUMNS))

  const handleColumnsChange = (keys: string[]) => {
    const next = keys as AdminColumnKey[]
    setColumnsState(next)
    saveVisibleKeys(ADMIN_COLUMNS_STORAGE_KEY, next)
  }

  // Hooks run on every render (the role check comes after them); queries only fetch for admins.
  const { data: users = [], isLoading } = useQuery<AdminUser[]>({
    queryKey: ['admin-users'],
    queryFn: () => api.get('/admin/users').then(r => r.data.data),
    enabled: isAdmin,
  })

  const { data: health } = useQuery<HealthResponse>({
    queryKey: ['admin-health'],
    queryFn: () => api.get('/admin/health').then(r => r.data.data),
    refetchInterval: 60_000,
    enabled: isAdmin,
  })

  const toggleActive = useMutation({
    mutationFn: ({ id, active }: { id: number; active: boolean }) =>
      api.patch(`/admin/users/${id}/status`, null, { params: { active } }),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ['admin-users'] })
      setNotice(null)
    },
    onError: e => setNotice({ kind: 'error', title: apiError(e, 'Failed to update user status') }),
  })

  const createUser = useMutation({
    mutationFn: () => api.post('/admin/users', form),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ['admin-users'] })
      setNotice({ kind: 'ok', title: `Created ${form.email}.` })
      setShowForm(false)
      setForm(EMPTY_FORM)
      setFormError('')
    },
    onError: e => setFormError(apiError(e, 'Failed to create user')),
  })

  const closeReset = useCallback(() => setResetTarget(null), [])

  const connectedById = useMemo(
    () => new Map((health?.zerodhaStatuses ?? []).map(s => [s.userId, s.connected])), [health])

  if (!isAdmin) return <Navigate to="/" replace />

  const handleSubmit = (e: FormEvent) => { e.preventDefault(); setFormError(''); createUser.mutate() }
  const set = (k: keyof typeof EMPTY_FORM) => (e: ChangeEvent<HTMLInputElement | HTMLSelectElement>) =>
    setForm(f => ({ ...f, [k]: e.target.value }))

  const columnCells: Record<AdminColumnKey, (u: AdminUser) => ReactNode> = {
    email: u => <span className="text-gray-500">{u.email}</span>,
    role: u => <Badge label={u.role} variant={u.role === 'ADMIN' ? 'indigo' : 'gray'} />,
    status: u => <Badge label={u.active ? 'Active' : 'Disabled'} variant={u.active ? 'green' : 'red'} />,
    zerodha: u => {
      const connected = connectedById.get(u.id)
      if (connected == null) return <span className="text-gray-300">—</span>
      return (
        <span className="inline-flex items-center gap-1.5 text-xs text-gray-600">
          <span className={`h-1.5 w-1.5 rounded-full ${connected ? 'bg-emerald-fill' : 'bg-gray-300'}`} />
          {connected ? 'Connected' : 'Not connected'}
        </span>
      )
    },
    lastLogin: u => u.lastLoginAt
      ? <time dateTime={u.lastLoginAt} title={new Date(u.lastLoginAt).toLocaleString('en-IN')}
              className="font-mono text-xs text-gray-500">{fmtDateTime(u.lastLoginAt)}</time>
      : <span className="text-xs text-gray-400">Never</span>,
    joined: u => <span className="font-mono text-xs text-gray-500">{new Date(u.createdAt).toLocaleDateString('en-IN')}</span>,
  }

  const connected = health?.zerodhaStatuses.filter(s => s.connected).length ?? 0

  return (
    <div className={PAGE}>
      <PageHeader
        title="Admin"
        subtitle="System health and user accounts."
        actions={
          <button onClick={() => setShowForm(v => !v)} className={BTN_PRIMARY}>
            {showForm ? 'Cancel' : '+ New User'}
          </button>
        }
      />

      {notice && <NoticeBanner notice={notice} onDismiss={() => setNotice(null)} />}

      {health && (
        <SummaryStrip label="System health" items={[
          {
            label: 'Instrument cache',
            value: health.instrumentCacheLoaded ? health.instrumentCacheSize.toLocaleString('en-IN') : 'Not loaded',
            tone: health.instrumentCacheLoaded ? undefined : 'text-red-600',
            hint: health.instrumentCacheLoaded ? 'symbols loaded' : 'orders cannot be placed',
          },
          {
            label: 'Last sheet sync',
            value: health.lastSyncAt ? fmtDateTime(health.lastSyncAt) : 'Never',
            hint: health.lastSyncAt ? `${health.lastSyncAdded} added · ${health.lastSyncModified} modified` : undefined,
          },
          {
            label: 'Zerodha connected',
            value: `${connected} / ${health.zerodhaStatuses.length}`,
            tone: connected < health.zerodhaStatuses.length ? 'text-amber-600' : undefined,
            hint: 'users with a live session',
          },
          { label: 'Users', value: String(users.length), hint: `${users.filter(u => !u.active).length} disabled` },
        ]} />
      )}

      {showForm && (
        <section aria-label="Create user" className="mt-4 rounded-xl border border-accent-100 bg-accent-50/40 p-5">
          <h2 className="mb-4 text-sm font-semibold text-gray-900">Create User</h2>
          <form onSubmit={handleSubmit} className="grid grid-cols-2 gap-4 lg:grid-cols-4">
            {([
              { k: 'name', label: 'Name', type: 'text', ph: 'Full name' },
              { k: 'email', label: 'Email', type: 'email', ph: 'user@example.com' },
              { k: 'password', label: 'Password', type: 'password', ph: 'Min 8 characters' },
            ] as const).map(({ k, label, type, ph }) => (
              <div key={k}>
                <label className="mb-1 block text-xs font-medium text-gray-600">{label}</label>
                <input type={type} value={form[k]} onChange={set(k)} placeholder={ph} required className={inputCls} />
              </div>
            ))}
            <div>
              <label className="mb-1 block text-xs font-medium text-gray-600">Role</label>
              <select value={form.role} onChange={set('role')} className={inputCls}>
                <option value="USER">User</option>
                <option value="ADMIN">Admin</option>
              </select>
            </div>
            <div className="col-span-2 flex items-end gap-2 lg:col-span-4">
              {formError && <p className="text-xs text-red-600">{formError}</p>}
              <button type="submit" disabled={createUser.isPending} className={BTN_PRIMARY}>
                {createUser.isPending ? 'Creating…' : 'Create User'}
              </button>
            </div>
          </form>
        </section>
      )}

      <div className="mt-8 flex items-center justify-between">
        <h2 className="text-sm font-semibold text-gray-950">Users</h2>
        <CustomizePanel label="Customize columns" options={ADMIN_COLUMN_OPTIONS} visibleKeys={columns}
                        onChange={handleColumnsChange} defaultKeys={DEFAULT_ADMIN_COLUMNS} reorderOnly />
      </div>

      <div className={TABLE_WRAP}>
        {isLoading ? (
          <p className={EMPTY}>Loading…</p>
        ) : (
          <table className="min-w-full text-sm">
            <thead className={THEAD}>
              <tr>
                <th className={TH}>Name</th>
                {columns.map(key => <th key={key} className={TH}>{ADMIN_COLUMN_LABELS[key]}</th>)}
                <th className={TH}>Actions</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-gray-100">
              {users.map(u => (
                <tr key={u.id} className={`hover:bg-gray-50/60 ${u.active ? '' : 'opacity-60'}`}>
                  <td className={`${TD} font-semibold text-gray-900`}>{u.name}</td>
                  {columns.map(key => <td key={key} className={TD}>{columnCells[key](u)}</td>)}
                  <td className={TD}>
                    {u.id !== user?.id && (
                      <div className="flex gap-2">
                        <button onClick={() => setResetTarget(u)} className={ROW_BTN_NEUTRAL}
                                aria-label={`Reset password for ${u.name}`}>
                          Reset password
                        </button>
                        <button onClick={() => toggleActive.mutate({ id: u.id, active: !u.active })}
                                className={u.active ? ROW_BTN_DANGER : ROW_BTN_ENABLE}>
                          {u.active ? 'Disable' : 'Enable'}
                        </button>
                      </div>
                    )}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>

      {resetTarget && <ResetPasswordModal target={resetTarget} onClose={closeReset} />}
    </div>
  )
}
