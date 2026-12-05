import { createBrowserRouter, Navigate, Outlet, useRouteError } from 'react-router'
import { RequireRole } from '@/app/session'
import { Toaster } from '@/app/toast'
import { BackOfficeLayout } from '@/components/layout/BackOfficeLayout'
import { StudentLayout } from '@/components/layout/StudentLayout'
import { ErrorState, LoadingState } from '@/components/ui/States'
import { ScreenIndex } from '@/dev/ScreenIndex'

// Sign-in and the pages opened from emails are in the first chunk; every other page loads on its first visit.

import FirstPassword from '@/pages/auth/FirstPassword'
import ForgotPassword from '@/pages/auth/ForgotPassword'
import ResetPassword from '@/pages/auth/ResetPassword'
import SignIn from '@/pages/auth/SignIn'
import NotFound from '@/pages/common/NotFound'
import { loadPortalTexts, t } from '@/i18n'
const Announcements = () => import('@/pages/common/Announcements')
const Profile = () => import('@/pages/common/Profile')
const FamilyDays = () => import('@/pages/manager/FamilyDays')
const FamilyDayDetail = () => import('@/pages/manager/FamilyDayDetail')
const VisitorDesk = () => import('@/pages/staff/VisitorDesk')
const FamilyDayStats = () => import('@/pages/manager/FamilyDayStats')
const FamilyDayStatsDetail = () => import('@/pages/manager/FamilyDayStatsDetail')
const MyFamilyDays = () => import('@/pages/student/FamilyDays')
const MyFamilyDay = () => import('@/pages/student/FamilyDayDetail')
const TermRequests = () => import('@/pages/registration/TermRequests')

// Student — 05 Web – Student
const StudentHome = () => import('@/pages/student/StudentHome')
const ApplyTerm = () => import('@/pages/student/apply/ApplyTerm')
const ApplyRoom = () => import('@/pages/student/apply/ApplyRoom')
const ApplyRoommate = () => import('@/pages/student/apply/ApplyRoommate')
const ApplyPersonal = () => import('@/pages/student/apply/ApplyPersonal')
const ApplyReview = () => import('@/pages/student/apply/ApplyReview')
const MyApplications = () => import('@/pages/student/MyApplications')
const ApplicationDetail = () => import('@/pages/student/ApplicationDetail')
const RoommateInvitation = () => import('@/pages/student/RoommateInvitation')
const Round2Offer = () => import('@/pages/student/Round2Offer')
const Round2Choice = () => import('@/pages/student/Round2Choice')
const MyInvoices = () => import('@/pages/student/MyInvoices')
const InvoicePayment = () => import('@/pages/student/InvoicePayment')
const InvoiceDetail = () => import('@/pages/student/InvoiceDetail')
const MyRoom = () => import('@/pages/student/MyRoom')
const CheckInInventory = () => import('@/pages/student/CheckInInventory')
const CheckOut = () => import('@/pages/student/CheckOut')
const MyRequests = () => import('@/pages/student/MyRequests')
const Notifications = () => import('@/pages/student/Notifications')
const NewMaintenanceRequest = () => import('@/pages/student/NewMaintenanceRequest')
const NewRoomChangeRequest = () => import('@/pages/student/NewRoomChangeRequest')
const SwapSpecific = () => import('@/pages/student/SwapSpecific')
const SwapBoard = () => import('@/pages/student/SwapBoard')
const SwapInvitation = () => import('@/pages/student/SwapInvitation')
const Verification = () => import('@/pages/student/Verification')
const RegistrationPeriod = () => import('@/pages/student/RegistrationPeriod')

// Staff — 06 Web – Staff
const StaffDashboard = () => import('@/pages/staff/StaffDashboard')
const MySchedule = () => import('@/pages/staff/MySchedule')
const ApplicationQueue = () => import('@/pages/staff/ApplicationQueue')
const ApplicationReview = () => import('@/pages/staff/ApplicationReview')
const Payments = () => import('@/pages/staff/Payments')
const AssignmentRuns = () => import('@/pages/staff/AssignmentRuns')
const ProposalReview = () => import('@/pages/staff/ProposalReview')
const Inventory = () => import('@/pages/staff/Inventory')
const RoomHub = () => import('@/pages/staff/RoomHub')
const DoorCodes = () => import('@/pages/staff/DoorCodes')
const Furniture = () => import('@/pages/staff/Furniture')
const RoomClassesByTerm = () => import('@/pages/manager/RoomClassesByTerm')
const MaintenanceQueue = () => import('@/pages/staff/MaintenanceQueue')
const MaintenanceDetail = () => import('@/pages/staff/MaintenanceDetail')
const RoomChangeQueue = () => import('@/pages/staff/RoomChangeQueue')
const SwapRequests = () => import('@/pages/staff/SwapRequests')
const OperationalMoves = () => import('@/pages/staff/OperationalMoves')
const TermTransition = () => import('@/pages/transition/TermTransition')
const CheckInDesk = () => import('@/pages/staff/CheckInDesk')
const CheckOutOverview = () => import('@/pages/staff/check-out/OverviewPage')
const CheckOutStudent = () => import('@/pages/staff/check-out/StudentCheckOutPage')
const CheckOutMeters = () => import('@/pages/staff/check-out/MeterReadingPage')
const CheckOutFurniture = () => import('@/pages/staff/check-out/FurnitureCheckPage')
const CheckOutSettlement = () => import('@/pages/staff/check-out/SettlementPage')
const CheckinOverview = () => import('@/pages/staff/checkin-reports/OverviewPage')
const CheckinStudentReports = () => import('@/pages/staff/checkin-reports/StudentReportsPage')
const CheckinReportDetail = () => import('@/pages/staff/checkin-reports/ReportDetailPage')
const CheckinCompare = () => import('@/pages/staff/checkin-reports/ComparePage')
const CheckinEvidence = () => import('@/pages/staff/checkin-reports/EvidencePage')
const FinalReports = () => import('@/pages/staff/checkin-reports/FinalReportsPage')
const MeterReadings = () => import('@/pages/staff/MeterReadings')
const InspectionChecklist = () => import('@/pages/staff/InspectionChecklist')
const InspectionRoomPage = () => import('@/pages/staff/inspections/InspectionRoomPage')

// Manager — 07 Web – Manager
const ManagerDashboard = () => import('@/pages/manager/ManagerDashboard')
const Approvals = () => import('@/pages/manager/Approvals')
const CheckOutReviews = () => import('@/pages/manager/CheckOutReviews')
const BlockFinance = () => import('@/pages/manager/BlockFinance')
const BlockStaff = () => import('@/pages/manager/BlockStaff')
const RoutingRules = () => import('@/pages/manager/RoutingRules')
const Escalations = () => import('@/pages/manager/Escalations')
const BlockReports = () => import('@/pages/manager/BlockReports')
const BlockSettings = () => import('@/pages/manager/BlockSettings')
const InspectionSchedule = () => import('@/pages/manager/InspectionSchedule')
const Students = () => import('@/pages/manager/Students')
const StudentHub = () => import('@/pages/manager/StudentHub')
const StudentImport = () => import('@/pages/manager/StudentImport')
const ErasureRequests = () => import('@/pages/manager/ErasureRequests')
const MyData = () => import('@/pages/student/MyData')
const StaffAccounts = () => import('@/pages/manager/StaffAccounts')
const StaffActivity = () => import('@/pages/manager/StaffActivity')
const StaffSchedule = () => import('@/pages/manager/StaffSchedule')
const TermDashboard = () => import('@/pages/manager/TermDashboard')
const PaymentClaims = () => import('@/pages/manager/PaymentClaims')
const Terminations = () => import('@/pages/manager/Terminations')
const Reconciliation = () => import('@/pages/manager/Reconciliation')

// Admin — 08 Web – Admin
const AdminDashboard = () => import('@/pages/admin/AdminDashboard')
const Terms = () => import('@/pages/admin/Terms')
const TermWizard = () => import('@/pages/admin/TermWizard')
const NewTerm = () => import('@/pages/admin/NewTerm')
const RefundsTerminations = () => import('@/pages/admin/RefundsTerminations')
const RoomTypes = () => import('@/pages/admin/RoomTypes')
const RoomClasses = () => import('@/pages/admin/RoomClasses')
const FurnitureTypes = () => import('@/pages/admin/FurnitureTypes')
const EligibilityRules = () => import('@/pages/admin/EligibilityRules')
const MatchingCriteria = () => import('@/pages/admin/MatchingCriteria')
const InspectionChecklists = () => import('@/pages/admin/InspectionChecklists')
const MaintenanceLevels = () => import('@/pages/admin/MaintenanceLevels')
const MaintenanceGuide = () => import('@/pages/staff/MaintenanceGuide')
const NotificationTemplates = () => import('@/pages/admin/NotificationTemplates')
const SendEmail = () => import('@/pages/admin/SendEmail')
const SystemParameters = () => import('@/pages/admin/SystemParameters')
const DemoData = () => import('@/pages/admin/DemoData')
const Buildings = () => import('@/pages/admin/Buildings')
const UsersRoles = () => import('@/pages/admin/UsersRoles')
const OccupancyReport = () => import('@/pages/manager/OccupancyReport')
const FinancialReport = () => import('@/pages/manager/FinancialReport')
const AuditLog = () => import('@/pages/admin/AuditLog')
const SystemHealth = () => import('@/pages/admin/SystemHealth')

// Development only: every state of the date and time pickers.
const DevPickers = () => import('@/dev/Pickers')

function RootLayout() {
  return (
    <>
      <Outlet />
      <Toaster />
      {import.meta.env.DEV && <ScreenIndex />}
    </>
  )
}

/** A page that failed while showing: a short apology in the user's language, Retry reloads it. */
function PageCrash() {
  const error = useRouteError()
  console.error(error)
  return <ErrorState title="This page ran into a problem" error={{ message: t('Try again. If it keeps happening, tell the dormitory office what you were doing.') }} onRetry={() => window.location.reload()} className="min-h-80" />
}

/** Shown while the first page's code loads; later navigations keep the current page until the next one is ready. */
function PageLoading() {
  return <LoadingState className="min-h-screen" />
}

// Staff and Manager › Check-in inventories (pages/staff/checkin-reports): the queue (…/bulk goes to ?mode=bulk),
// one student's three reports, one report, the comparison and the student's photos.
const checkinReportRoutes = [
  { path: 'check-in/inventories', ...page(CheckinOverview) },
  { path: 'check-in/inventories/bulk', ...page(CheckinOverview) },
  { path: 'check-in/inventories/:id', ...page(CheckinStudentReports) },
  { path: 'check-in/inventories/:id/report/:n', ...page(CheckinReportDetail) },
  { path: 'check-in/inventories/:id/compare', ...page(CheckinCompare) },
  { path: 'check-in/inventories/:id/evidence', ...page(CheckinEvidence) },
]

const RELOADED_KEY = 'campusstay-chunk-reload'

/**
 * A page loaded on its first visit, in its own chunk, so a portal does not download every other portal's screens.
 * After a deploy the old chunk names are gone: a failed load reloads the page once to get the new ones.
 */
function page(load, props) {
  return {
    lazy: async () => {
      try {
        const { default: Page } = await load()
        sessionStorage.removeItem(RELOADED_KEY)
        return { element: <Page {...props} /> }
      } catch (error) {
        if (!sessionStorage.getItem(RELOADED_KEY)) {
          sessionStorage.setItem(RELOADED_KEY, '1')
          window.location.reload()
          return new Promise(() => {})
        }
        throw error
      }
    },
  }
}

/** A portal: role guard → layout → pages. */
function portal(role, layout, children) {
  // The portal's Vietnamese texts load before its first page shows (WEB-ADM-32).
  // A page that throws shows PageCrash inside the shell (band and menu stay), never the router's English default.
  return { path: role, element: <RequireRole role={role} />, loader: () => loadPortalTexts(role).then(() => null), children: [{ element: layout, children: [{ errorElement: <PageCrash />, children }] }] }
}

export const router = createBrowserRouter([
  {
    element: <RootLayout />,
    HydrateFallback: PageLoading,
    errorElement: <PageCrash />,
    children: [
      { index: true, element: <Navigate to="/signin" replace /> },
      { path: 'signin', element: <SignIn /> },
      // Public pages opened from emails (contract C-13): /reset-password?token=… and /set-password?token=…
      { path: 'forgot-password', element: <ForgotPassword /> },
      { path: 'reset-password', element: <ResetPassword mode="reset" /> },
      { path: 'set-password', element: <ResetPassword mode="invite" /> },
      // Signed in, before any portal: the first password of an account from Google sign-up (ADR-26).
      { path: 'account/password', element: <FirstPassword /> },
      ...(import.meta.env.DEV ? [{ path: 'dev/pickers', ...page(DevPickers) }] : []),

      portal('student', <StudentLayout />, [
        { index: true, ...page(StudentHome) },
        { path: 'apply', element: <Navigate to="/student/apply/term" replace /> },
        { path: 'apply/term', ...page(ApplyTerm) },
        { path: 'apply/room', ...page(ApplyRoom) },
        { path: 'apply/roommate', ...page(ApplyRoommate) },
        { path: 'apply/personal', ...page(ApplyPersonal) },
        { path: 'apply/review', ...page(ApplyReview) },
        { path: 'applications', ...page(MyApplications) },
        { path: 'applications/:id', ...page(ApplicationDetail) },
        { path: 'applications/:id/round2', ...page(Round2Choice) },
        { path: 'roommate-invitation', ...page(RoommateInvitation) },
        { path: 'round-2-offer', ...page(Round2Offer) },
        { path: 'invoices', ...page(MyInvoices) },
        { path: 'invoices/:id', ...page(InvoiceDetail) },
        { path: 'invoices/:id/pay', ...page(InvoicePayment) },
        { path: 'room', ...page(MyRoom) },
        { path: 'room/inventory', ...page(CheckInInventory) },
        { path: 'room/check-out', ...page(CheckOut) },
        { path: 'requests', ...page(MyRequests) },
        { path: 'requests/maintenance/new', ...page(NewMaintenanceRequest) },
        { path: 'requests/room-change/new', ...page(NewRoomChangeRequest) },
        { path: 'requests/swap/new', ...page(SwapSpecific) },
        { path: 'requests/swap/board', ...page(SwapBoard) },
        { path: 'requests/swap/invitations/:id', ...page(SwapInvitation) },
        { path: 'notifications', ...page(Notifications) },
        { path: 'verification', ...page(Verification) },
        { path: 'my-data', ...page(MyData) },
        { path: 'profile', ...page(Profile, { role: 'student' }) },
        { path: 'registration-periods/:termId', ...page(RegistrationPeriod) },
        { path: 'family-days', ...page(MyFamilyDays) },
        { path: 'family-days/:id', ...page(MyFamilyDay) },
      ]),

      // Staff work for their Blocks: desk, rooms, maintenance, inspections and meters (ADR-19).
      portal('staff', <BackOfficeLayout role="staff" />, [
        { index: true, ...page(StaffDashboard) },
        { path: 'schedule', ...page(MySchedule) },
        { path: 'inventory', ...page(Inventory) },
        { path: 'rooms/:code', ...page(RoomHub) },
        { path: 'door-codes', ...page(DoorCodes) },
        { path: 'furniture', ...page(Furniture) },
        { path: 'meter-readings', ...page(MeterReadings) },
        { path: 'maintenance', ...page(MaintenanceQueue) },
        { path: 'maintenance/:id', ...page(MaintenanceDetail) },
        { path: 'maintenance-levels', ...page(MaintenanceGuide) },
        { path: 'inspections', ...page(InspectionChecklist) },
        { path: 'inspections/:runId/rooms/:roomCode', ...page(InspectionRoomPage) },
        { path: 'room-changes', ...page(RoomChangeQueue) },
        { path: 'room-changes/swaps', ...page(SwapRequests) },
        { path: 'next-term', ...page(TermTransition) },
        { path: 'next-term/:tab', ...page(TermTransition) },
        { path: 'moves', ...page(OperationalMoves) },
        { path: 'check-in', ...page(CheckInDesk) },
        ...checkinReportRoutes,
        { path: 'final-reports', ...page(FinalReports) },
        { path: 'check-out', ...page(CheckOutOverview) },
        { path: 'check-out/:id', ...page(CheckOutStudent) },
        { path: 'check-out/:id/meters', ...page(CheckOutMeters) },
        { path: 'check-out/:id/furniture', ...page(CheckOutFurniture) },
        { path: 'check-out/:id/settlement', ...page(CheckOutSettlement) },
        { path: 'students', ...page(Students) },
        { path: 'students/:id', ...page(StudentHub) },
        { path: 'family-days', ...page(FamilyDays) },
        { path: 'family-days/:id', ...page(FamilyDayDetail) },
        { path: 'family-days/:id/desk', ...page(VisitorDesk) },
        { path: 'family-day-stats', ...page(FamilyDayStats) },
        { path: 'family-day-stats/:id', ...page(FamilyDayStatsDetail) },
        { path: 'announcements', ...page(Announcements) },
        { path: 'profile', ...page(Profile, { role: 'staff' }) },
      ]),

      // Managers work for every Block: registration, assignment, payments and decisions (ADR-19). They share
      // the Staff screens for rooms, maintenance and room changes, with a Block filter.
      portal('manager', <BackOfficeLayout role="manager" />, [
        { index: true, ...page(ManagerDashboard) },
        { path: 'approvals', ...page(Approvals, { tab: 'late-check-in' }) },
        { path: 'approvals/late-check-in', ...page(Approvals, { tab: 'late-check-in' }) },
        { path: 'approvals/check-out-charges', ...page(CheckOutReviews) },
        { path: 'applications', ...page(ApplicationQueue) },
        { path: 'applications/:id', ...page(ApplicationReview) },
        { path: 'assignment', ...page(AssignmentRuns) },
        { path: 'assignment/:runId', ...page(ProposalReview) },
        { path: 'payments', ...page(Payments) },
        { path: 'payment-claims', ...page(PaymentClaims) },
        { path: 'terminations', ...page(Terminations) },
        { path: 'family-days', ...page(FamilyDays) },
        { path: 'family-days/:id', ...page(FamilyDayDetail) },
        { path: 'family-days/:id/desk', ...page(VisitorDesk) },
        { path: 'family-day-stats', ...page(FamilyDayStats) },
        { path: 'family-day-stats/:id', ...page(FamilyDayStatsDetail) },
        { path: 'room-changes', ...page(RoomChangeQueue) },
        { path: 'room-changes/swaps', ...page(SwapRequests) },
        { path: 'next-term', ...page(TermTransition) },
        { path: 'next-term/:tab', ...page(TermTransition) },
        { path: 'moves', ...page(OperationalMoves) },
        { path: 'reconciliation', ...page(Reconciliation) },
        { path: 'inventory', ...page(Inventory) },
        { path: 'rooms/:code', ...page(RoomHub) },
        { path: 'room-classes', ...page(RoomClassesByTerm) },
        { path: 'door-codes', ...page(DoorCodes) },
        { path: 'furniture', ...page(Furniture) },
        { path: 'maintenance', ...page(MaintenanceQueue) },
        { path: 'maintenance/:id', ...page(MaintenanceDetail) },
        { path: 'maintenance-levels', ...page(MaintenanceGuide) },
        { path: 'inspections', ...page(InspectionSchedule) },
        // The runs Staff sent: each Room's report, read-only (user decision 25/11/2026).
        { path: 'inspections/:runId/rooms/:roomCode', ...page(InspectionRoomPage) },
        { path: 'final-reports', ...page(FinalReports) },
        ...checkinReportRoutes,
        { path: 'finance', ...page(BlockFinance) },
        { path: 'staff', ...page(BlockStaff) },
        { path: 'routing-rules', ...page(RoutingRules) },
        { path: 'escalations', ...page(Escalations) },
        { path: 'reports', ...page(BlockReports) },
        { path: 'reports/occupancy', ...page(OccupancyReport) },
        { path: 'reports/financial', ...page(FinancialReport) },
        { path: 'block-settings', ...page(BlockSettings) },
        { path: 'students', ...page(Students) },
        { path: 'students/:id', ...page(StudentHub) },
        { path: 'student-import', ...page(StudentImport) },
        { path: 'erasure-requests', ...page(ErasureRequests) },
        { path: 'staff-accounts', ...page(StaffAccounts) },
        { path: 'staff-activity', ...page(StaffActivity) },
        { path: 'staff-schedule', ...page(StaffSchedule) },
        { path: 'term-requests', ...page(TermRequests) },
        { path: 'terms', ...page(TermDashboard) },
        { path: 'terms/:id', ...page(TermDashboard) },
        { path: 'announcements', ...page(Announcements) },
        { path: 'profile', ...page(Profile, { role: 'manager' }) },
      ]),

      portal('admin', <BackOfficeLayout role="admin" />, [
        { index: true, ...page(AdminDashboard) },
        { path: 'terms', ...page(Terms) },
        { path: 'terms/new', ...page(NewTerm) },
        { path: 'terms/:id', ...page(TermWizard) },
        { path: 'term-requests', ...page(TermRequests) },
        // Deadlines and reminders is a section of System parameters since 22/11/2026.
        { path: 'deadlines', element: <Navigate to="/admin/system-parameters#deadlines" replace /> },
        { path: 'refunds', ...page(RefundsTerminations) },
        // Stay and renewal is a section of System parameters since 22/11/2026.
        { path: 'stay', element: <Navigate to="/admin/system-parameters#stay" replace /> },
        { path: 'announcements', ...page(Announcements) },
        { path: 'profile', ...page(Profile, { role: 'admin' }) },
        { path: 'room-types', ...page(RoomTypes) },
        { path: 'room-classes', ...page(RoomClasses) },
        // The Deposit is a section of System parameters since 22/11/2026; old links still land there.
        { path: 'fees', element: <Navigate to="/admin/system-parameters#deposit" replace /> },
        // Utility billing and the Utility deposit are sections of System parameters since 22/11/2026.
        { path: 'utility', element: <Navigate to="/admin/system-parameters#utility-billing" replace /> },
        { path: 'eligibility', ...page(EligibilityRules) },
        { path: 'matching', ...page(MatchingCriteria) },
        { path: 'inspection-checklists', ...page(InspectionChecklists) },
        { path: 'maintenance-levels', ...page(MaintenanceLevels) },
        { path: 'maintenance-guide', ...page(MaintenanceGuide) },
        { path: 'notifications', ...page(NotificationTemplates) },
        { path: 'notifications/send', ...page(SendEmail) },
        { path: 'system-parameters', ...page(SystemParameters) },
        { path: 'demo', ...page(DemoData) },
        { path: 'buildings', ...page(Buildings) },
        { path: 'furniture-types', ...page(FurnitureTypes) },
        { path: 'users', ...page(UsersRoles) },
        { path: 'audit-log', ...page(AuditLog) },
        { path: 'system-health', ...page(SystemHealth) },
        { path: 'students', ...page(Students) },
        { path: 'students/:id', ...page(StudentHub) },
        { path: 'student-import', ...page(StudentImport) },
      ]),

      { path: '*', element: <NotFound /> },
    ],
  },
])
