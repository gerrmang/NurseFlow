import type { ReactNode } from 'react'
import { Navigate, Route, Routes, useParams } from 'react-router'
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
import { ScheduleSettingsPage } from './pages/ScheduleSettingsPage'
import { HolidaySettingsPage } from './pages/HolidaySettingsPage'
import { NightSettingsPage } from './pages/NightSettingsPage'
import { DraftRosterPage } from './pages/DraftRosterPage'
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
        <Route path="/wards/:wardId/staff" element={<StaffAdminRoute />} />
        <Route path="/wards/:wardId/off-requests" element={<OffRequestsRoute />} />
        <Route path="/wards/:wardId/schedule-settings" element={<ScheduleSettingsRoute />} />
        <Route path="/wards/:wardId/holiday-settings" element={<HolidaySettingsRoute />} />
        <Route path="/wards/:wardId/night-settings" element={<NightSettingsRoute />} />
        <Route path="/wards/:wardId/draft-roster" element={<DraftRosterRoute />} />
        <Route path="/wards/:wardId/published-roster" element={<PublishedRosterRoute />} />
        <Route path="*" element={<NotFoundPage />} />
      </Routes>
    </>
  )
}

function OffRequestsRoute() {
  const { wardId = '' } = useParams()
  return <RequireSession>{(user, epoch) => <WardShell wardId={wardId} current="off-requests"><OffRequestsPage key={`${user.userId}:${epoch}:${wardId}`} wardId={wardId} /></WardShell>}</RequireSession>
}

function ScheduleSettingsRoute() {
  const { wardId = '' } = useParams()
  return <RequireSession>{(user, epoch) => <ScheduleSettingsPage key={`${user.userId}:${epoch}:${wardId}`} wardId={wardId} />}</RequireSession>
}

function HolidaySettingsRoute() {
  const { wardId = '' } = useParams()
  return <RequireSession>{(user, epoch) => <HolidaySettingsPage key={`${user.userId}:${epoch}:${wardId}`} wardId={wardId} />}</RequireSession>
}

function NightSettingsRoute() {
  const { wardId = '' } = useParams()
  return <RequireSession>{(user, epoch) => <NightSettingsPage key={`${user.userId}:${epoch}:${wardId}`} wardId={wardId} />}</RequireSession>
}

function DraftRosterRoute() {
  const { wardId = '' } = useParams()
  return <RequireSession>{(user, epoch) => <DraftRosterPage key={`${user.userId}:${epoch}:${wardId}`} wardId={wardId} />}</RequireSession>
}

function PublishedRosterRoute() {
  const { wardId = '' } = useParams()
  return <RequireSession>{(user, epoch) => <WardShell wardId={wardId} current="published-roster"><PublishedRosterPage key={`${user.userId}:${epoch}:${wardId}`} wardId={wardId} /></WardShell>}</RequireSession>
}

function StaffAdminRoute() {
  const { wardId = '' } = useParams()
  return <RequireSession>{(user, epoch) => <WardShell wardId={wardId} current="staff"><StaffAdminPage key={`${user.userId}:${epoch}:${wardId}`} wardId={wardId} /></WardShell>}</RequireSession>
}

function WardHomeRoute() {
  const { wardId = '' } = useParams()
  return <RequireSession>{(user, epoch) => <WardHomePage key={`${user.userId}:${epoch}:${wardId}`} wardId={wardId} />}</RequireSession>
}

function WardMoreRoute() {
  const { wardId = '' } = useParams()
  return <RequireSession>{(user, epoch) => <WardMorePage key={`${user.userId}:${epoch}:${wardId}`} wardId={wardId} />}</RequireSession>
}

function InvitationAdminRoute() {
  const { wardId = '' } = useParams()
  return (
    <RequireSession>
      {(user, epoch) => <InvitationAdminPage key={`${user.userId}:${epoch}:${wardId}`} wardId={wardId} />}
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
