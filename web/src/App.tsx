import type { ReactNode } from 'react'
import { Navigate, Route, Routes, useParams } from 'react-router'
import { InvitationAdminPage } from './pages/InvitationAdminPage'
import { JoinInvitePage } from './pages/JoinInvitePage'
import { KakaoCallbackPage } from './pages/KakaoCallbackPage'
import { LoginPage } from './pages/LoginPage'
import { NotFoundPage } from './pages/NotFoundPage'
import { SessionStatusView } from './pages/SessionStatusView'
import { WardsPage } from './pages/WardsPage'
import { PublishedRosterPage } from './pages/PublishedRosterPage'
import { WardCreatePage } from './pages/WardCreatePage'
import { StaffAdminPage } from './pages/StaffAdminPage'
import { OffRequestsPage } from './pages/OffRequestsPage'
import { ScheduleSettingsPage } from './pages/ScheduleSettingsPage'
import { HolidaySettingsPage } from './pages/HolidaySettingsPage'
import { DraftRosterPage } from './pages/DraftRosterPage'
import { INVITE_PATH } from './invite/inviteLink'
import { useSessionState } from './session/SessionContext'
import { CALLBACK_PATH, type SessionUser } from './session/SessionManager'
import { WardCreationGuard } from './ward/WardCreationGuard'
import { WardLayout } from './ui/WardLayout'
import { WardHomePage } from './pages/WardHomePage'
import { MorePage } from './pages/MorePage'
import { SetupPage } from './pages/SetupPage'
import { MyProfilePage } from './pages/MyProfilePage'
import { WardPolicyPage, type PolicyKind } from './pages/WardPolicyPage'

export function AppRoutes() {
  return (
    <>
      <WardCreationGuard />
      <WardLayout><Routes>
        <Route path="/" element={<HomeRedirect />} />
        <Route path="/login" element={<LoginPage />} />
        <Route path={CALLBACK_PATH} element={<KakaoCallbackPage />} />
        <Route path={INVITE_PATH} element={<JoinInvitePage />} />
        <Route
          path="/wards"
          element={<RequireSession>{(user, epoch) => <WardsPage key={`${user.userId}:${epoch}`} user={user} />}</RequireSession>}
        />
        <Route path="/wards/:wardId/invitations" element={<InvitationAdminRoute />} />
        <Route path="/wards/:wardId/home" element={<WardOverviewRoute page="home" />} />
        <Route path="/wards/:wardId/more" element={<WardOverviewRoute page="more" />} />
        <Route path="/wards/:wardId/setup" element={<WardOverviewRoute page="setup" />} />
        <Route path="/wards/:wardId/profile" element={<WardOverviewRoute page="profile" />} />
        <Route path="/wards/:wardId/policies/:kind" element={<WardPolicyRoute />} />
        <Route path="/wards/new" element={<RequireSession>{(user, epoch) => <WardCreatePage key={`${user.userId}:${epoch}`} epoch={epoch} />}</RequireSession>} />
        <Route path="/wards/:wardId/staff" element={<StaffAdminRoute />} />
        <Route path="/wards/:wardId/off-requests" element={<OffRequestsRoute />} />
        <Route path="/wards/:wardId/schedule-settings" element={<ScheduleSettingsRoute />} />
        <Route path="/wards/:wardId/holiday-settings" element={<HolidaySettingsRoute />} />
        <Route path="/wards/:wardId/draft-roster" element={<DraftRosterRoute />} />
        <Route path="/wards/:wardId/published-roster" element={<PublishedRosterRoute />} />
        <Route path="*" element={<NotFoundPage />} />
      </Routes></WardLayout>
    </>
  )
}

function WardOverviewRoute({ page }: { page: 'home' | 'more' | 'setup' | 'profile' }) {
  const { wardId = '' } = useParams()
  const Page = { home: WardHomePage, more: MorePage, setup: SetupPage, profile: MyProfilePage }[page]
  return <RequireSession>{(user, epoch) => <Page key={`${user.userId}:${epoch}:${wardId}:${page}`} wardId={wardId} />}</RequireSession>
}

function WardPolicyRoute() {
  const { wardId = '', kind = '' } = useParams()
  if (!['rules', 'night', 'career', 'support', 'eligibility'].includes(kind)) return <NotFoundPage />
  return <RequireSession>{(user, epoch) => <WardPolicyPage key={`${user.userId}:${epoch}:${wardId}:${kind}`} wardId={wardId} kind={kind as PolicyKind} />}</RequireSession>
}

function OffRequestsRoute() {
  const { wardId = '' } = useParams()
  return <RequireSession>{(user, epoch) => <OffRequestsPage key={`${user.userId}:${epoch}:${wardId}`} wardId={wardId} />}</RequireSession>
}

function ScheduleSettingsRoute() {
  const { wardId = '' } = useParams()
  return <RequireSession>{(user, epoch) => <ScheduleSettingsPage key={`${user.userId}:${epoch}:${wardId}`} wardId={wardId} />}</RequireSession>
}

function HolidaySettingsRoute() {
  const { wardId = '' } = useParams()
  return <RequireSession>{(user, epoch) => <HolidaySettingsPage key={`${user.userId}:${epoch}:${wardId}`} wardId={wardId} />}</RequireSession>
}

function DraftRosterRoute() {
  const { wardId = '' } = useParams()
  return <RequireSession>{(user, epoch) => <DraftRosterPage key={`${user.userId}:${epoch}:${wardId}`} wardId={wardId} />}</RequireSession>
}

function PublishedRosterRoute() {
  const { wardId = '' } = useParams()
  return <RequireSession>{(user, epoch) => <PublishedRosterPage key={`${user.userId}:${epoch}:${wardId}`} wardId={wardId} />}</RequireSession>
}

function StaffAdminRoute() {
  const { wardId = '' } = useParams()
  return <RequireSession>{(user, epoch) => <StaffAdminPage key={`${user.userId}:${epoch}:${wardId}`} wardId={wardId} />}</RequireSession>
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
  if (state.status === 'signedIn') return <Navigate to="/wards" replace state={{ autoEnter: true }} />
  if (state.status === 'signedOut') return <Navigate to="/login" replace />
  return <SessionStatusView />
}

export function RequireSession({ children }: { children: (user: SessionUser, epoch: number) => ReactNode }) {
  const state = useSessionState()
  if (state.status === 'signedIn') return <>{children(state.user, state.epoch)}</>
  if (state.status === 'signedOut') return <Navigate to="/login" replace />
  return <SessionStatusView />
}
