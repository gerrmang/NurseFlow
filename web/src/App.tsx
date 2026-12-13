import type { ReactNode } from 'react'
import { Navigate, Route, Routes, useLocation, useParams } from 'react-router'
import { InvitationAdminPage } from './pages/InvitationAdminPage'
import { JoinInvitePage } from './pages/JoinInvitePage'
import { KakaoCallbackPage } from './pages/KakaoCallbackPage'
import { LoginPage } from './pages/LoginPage'
import { NotFoundPage } from './pages/NotFoundPage'
import { SessionStatusView } from './pages/SessionStatusView'
import { AUTO_OPEN_WARD, WardsPage } from './pages/WardsPage'
import { PublishedRosterPage } from './pages/PublishedRosterPage'
import { WardCreatePage } from './pages/WardCreatePage'
import { StaffAdminPage } from './pages/StaffAdminPage'
import { OffRequestsPage } from './pages/OffRequestsPage'
import { WardSettingsPage } from './pages/WardSettingsPage'
import { DraftRosterPage } from './pages/DraftRosterPage'
import { RosterCheckPage } from './pages/RosterCheckPage'
import { INVITE_PATH } from './invite/inviteLink'
import { useSessionState } from './session/SessionContext'
import { CALLBACK_PATH, type SessionUser } from './session/SessionManager'
import { WardCreationGuard } from './ward/WardCreationGuard'
import { WardHomePage } from './pages/WardHomePage'
import { WardMorePage } from './pages/WardMorePage'
import { WardShell } from './ui/WardNav'

export function AppRoutes() {
  return (
    <>
      <WardCreationGuard />
      <Routes>
        <Route path="/" element={<HomeRedirect />} />
        <Route path="/login" element={<LoginPage />} />
        <Route path={CALLBACK_PATH} element={<KakaoCallbackPage />} />
        <Route path={INVITE_PATH} element={<JoinInvitePage />} />
        <Route
          path="/wards"
          element={<RequireSession>{(user, epoch) => <WardsPage key={`${user.userId}:${epoch}`} user={user} />}</RequireSession>}
        />
        <Route path="/wards/:wardId/invitations" element={<InvitationAdminRoute />} />
        <Route path="/wards/new" element={<RequireSession>{(user, epoch) => <WardCreatePage key={`${user.userId}:${epoch}`} epoch={epoch} />}</RequireSession>} />
        <Route path="/wards/:wardId" element={<WardHomeRoute />} />
        <Route path="/wards/:wardId/more" element={<WardMoreRoute />} />
        <Route path="/wards/:wardId/settings" element={<WardSettingsRoute />} />
        <Route path="/wards/:wardId/staff" element={<StaffAdminRoute />} />
        <Route path="/wards/:wardId/off-requests" element={<OffRequestsRoute />} />
        <Route path="/wards/:wardId/schedule-settings" element={<ScheduleSettingsRoute />} />
        <Route path="/wards/:wardId/holiday-settings" element={<HolidaySettingsRoute />} />
        <Route path="/wards/:wardId/night-settings" element={<NightSettingsRoute />} />
        <Route path="/wards/:wardId/draft-roster" element={<DraftRosterRoute />} />
        <Route path="/wards/:wardId/published-roster" element={<PublishedRosterRoute />} />
        <Route path="/wards/:wardId/roster-check" element={<RosterCheckRoute />} />
        <Route path="*" element={<NotFoundPage />} />
      </Routes>
    </>
  )
}

function OffRequestsRoute() {
  const { wardId = '' } = useParams()
  return <RequireSession>{(user, epoch) => <WardShell wardId={wardId}><OffRequestsPage key={`${user.userId}:${epoch}:${wardId}`} wardId={wardId} /></WardShell>}</RequireSession>
}

function WardSettingsRoute() {
  const { wardId = '' } = useParams()
  return <RequireSession>{(user, epoch) => <WardShell wardId={wardId}><WardSettingsPage key={`${user.userId}:${epoch}:${wardId}`} wardId={wardId} /></WardShell>}</RequireSession>
}

function ScheduleSettingsRoute() { return <SettingsEntry panel="schedule-settings" /> }

function HolidaySettingsRoute() { return <SettingsEntry panel="holiday-settings" /> }

function NightSettingsRoute() { return <SettingsEntry panel="night-settings" /> }

function DraftRosterRoute() {
  const { wardId = '' } = useParams()
  return <RequireSession>{(user, epoch) => <WardShell wardId={wardId}><DraftRosterPage key={`${user.userId}:${epoch}:${wardId}`} wardId={wardId} /></WardShell>}</RequireSession>
}

function RosterCheckRoute() {
  const { wardId = '' } = useParams()
  return <RequireSession>{(user, epoch) => <WardShell wardId={wardId}><RosterCheckPage key={`${user.userId}:${epoch}:${wardId}`} wardId={wardId} /></WardShell>}</RequireSession>
}

function PublishedRosterRoute() {
  const { wardId = '' } = useParams()
  return <RequireSession>{(user, epoch) => <WardShell wardId={wardId}><PublishedRosterPage key={`${user.userId}:${epoch}:${wardId}`} wardId={wardId} /></WardShell>}</RequireSession>
}

function StaffAdminRoute() {
  const { wardId = '' } = useParams()
  return <RequireSession>{(user, epoch) => <WardShell wardId={wardId}><StaffAdminPage key={`${user.userId}:${epoch}:${wardId}`} wardId={wardId} /></WardShell>}</RequireSession>
}

function WardHomeRoute() {
  const { wardId = '' } = useParams()
  return <RequireSession>{(user, epoch) => <WardShell wardId={wardId}><WardHomePage key={`${user.userId}:${epoch}:${wardId}`} wardId={wardId} /></WardShell>}</RequireSession>
}

function WardMoreRoute() {
  const { wardId = '' } = useParams()
  return <RequireSession>{(user, epoch) => <WardShell wardId={wardId}><WardMorePage key={`${user.userId}:${epoch}:${wardId}`} wardId={wardId} /></WardShell>}</RequireSession>
}

function InvitationAdminRoute() {
  const { wardId = '' } = useParams()
  return (
    <RequireSession>
      {(user, epoch) => <WardShell wardId={wardId}><InvitationAdminPage key={`${user.userId}:${epoch}:${wardId}`} wardId={wardId} /></WardShell>}
    </RequireSession>
  )
}

function HomeRedirect() {
  const state = useSessionState()
  if (state.status === 'signedIn') return <Navigate to="/wards" replace state={AUTO_OPEN_WARD} />
  if (state.status === 'signedOut') return <Navigate to="/login" replace />
  return <SessionStatusView />
}

export function RequireSession({ children }: { children: (user: SessionUser, epoch: number) => ReactNode }) {
  const state = useSessionState()
  if (state.status === 'signedIn') return <>{children(state.user, state.epoch)}</>
  if (state.status === 'signedOut') return <Navigate to="/login" replace />
  return <SessionStatusView />
}

function SettingsEntry({ panel }: { panel: string }) {
 const { wardId = '' } = useParams()
 const location = useLocation()
 const query = new URLSearchParams(location.search)
 const state = location.state as {month?: string} | null
 const now = new Date()
 const month = query.get('month') ?? state?.month ?? `${now.getFullYear()}-${String(now.getMonth()+1).padStart(2,'0')}`
 const next = new URLSearchParams({panel,entry:'1',...(month?{month}:{})})
 return <Navigate replace to={'/wards/'+encodeURIComponent(wardId)+'/draft-roster?'+next} />
}
