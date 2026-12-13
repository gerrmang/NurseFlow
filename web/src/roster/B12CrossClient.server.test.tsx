// @vitest-environment jsdom
import process from 'node:process'
import { render, screen, waitFor, cleanup } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { createNurseFlowApi, type AuthorizedFetch } from '../api/nurseflowApi'
import { createPublishedRosterApi, type PersonalCalendar } from '../api/publishedRosterApi'
import { PublishedRosterStore } from './PublishedRosterStore'
import { PublishedRosterPage } from '../pages/PublishedRosterPage'
import { SessionProvider } from '../session/SessionContext'
import type { SessionManager } from '../session/SessionManager'

// Session bootstrap alone is supplied by the fictional runtime. Production API parsing, store and React page run unchanged.
it.skipIf(process.env.NURSEFLOW_B12_E2E !== '1')('renders both Spring publications and reads the same revision and assignments as Android', async () => {
  const response = await fetch('http://127.0.0.1:18121/fixture')
  const fixture = await response.json() as { baseUrl: string; wardId: string; webSession: { accessToken: string }; cases: {
    name: string; month: string; revision: number; unfilled: number; personal: PersonalCalendar
  }[] }
  const authorized: AuthorizedFetch = async (path, init = {}) => {
    const headers = new Headers(init.headers)
    headers.set('Authorization', `Bearer ${fixture.webSession.accessToken}`)
    return await fetch(`${fixture.baseUrl}/api/v1${path}`, { ...init, headers: Object.fromEntries(headers.entries()), signal: undefined })
  }
  const api = createNurseFlowApi(authorized)
  const calendarApi = createPublishedRosterApi(authorized)
  const manager = { api, authorizedFetch: authorized } as unknown as SessionManager
  for (const c of fixture.cases) {
    const store = new PublishedRosterStore(fixture.wardId, calendarApi, api, new Date(), c.month)
    try {
      await store.load()
      const state = store.getState()
      expect(state.status).toBe('ready')
      expect(state.result?.mode).toBe('mine')
      expect(state.result?.calendar.revision).toBe(c.revision)
      expect(state.result?.mode === 'mine' && state.result.calendar.assignments).toEqual(c.personal.assignments)
      const ward = await calendarApi.ward(fixture.wardId, c.month)
      expect(ward.revision).toBe(c.revision)
      expect(ward.staffing.unfilled).toBe(c.unfilled)
      render(<MemoryRouter initialEntries={[`/?month=${c.month}`]}><SessionProvider manager={manager}>
        <PublishedRosterPage wardId={fixture.wardId} />
      </SessionProvider></MemoryRouter>)
      await waitFor(() => expect(screen.getAllByText('내 근무표').length).toBeGreaterThan(0))
      await waitFor(() => expect(screen.getAllByText('D').length).toBeGreaterThan(0))
      expect(screen.queryByRole('alert')).toBeNull()
    } finally { store.stop(); cleanup() }
  }
}, 60_000)
