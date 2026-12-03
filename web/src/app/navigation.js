import {
  Activity,
  Bed,
  Bell,
  Building,
  Calendar,
  CalendarClock,
  CalendarDays,
  CalendarRange,
  ChartColumn,
  Check,
  CircleCheck,
  ClipboardCheck,
  ClipboardList,
  CreditCard,
  FileSearch,
  FileText,
  Gauge,
  GraduationCap,
  HandCoins,
  HeartHandshake,
  House,
  KeyRound,
  Layers,
  LayoutDashboard,
  ListOrdered,
  LogIn,
  LogOut,
  Megaphone,
  Package,
  Repeat,
  RotateCcw,
  Scale,
  ScrollText,
  Settings,
  SlidersHorizontal,
  User,
  Users,
  Wrench,
} from 'lucide-react'

/*
 * Menus of every portal (Change Specification v2 §11.2). Labels are English keys, shown with t() where they are
 * drawn. Back-office menus are grouped by the work they belong to; Staff work for their Blocks, Managers for
 * every Block (ADR-19). Items for screens of later phases are added when those screens exist.
 */

/** A nav item is active on its own path, any sub-path, and any extra `match` prefixes. */
/**
 * A menu item is active on its own path, the paths in `match`, and the screens of its `tabs` (screens joined under
 * one entry and switched with the tab strip above the page, SectionTabs); `exclude` keeps a deeper path that has
 * its own entry (Next-Term fees under Term transition).
 */
export function isNavActive(item, pathname) {
  if (item.end) return pathname === item.to
  const under = (p) => pathname === p || pathname.startsWith(`${p}/`)
  if ((item.exclude ?? []).some(under)) return false
  return [item.to, ...(item.match ?? []), ...(item.tabs ?? []).map((tab) => tab.to)].some(under)
}

/** The menu item whose tabs hold this path, for the tab strip above the page; null when the page stands alone. */
export function tabGroupFor(role, pathname) {
  const items = backOffice[role]?.sections.flatMap((s) => s.items) ?? []
  return items.find((item) => item.tabs && item.tabs.some((tab) => pathname === tab.to || pathname.startsWith(`${tab.to}/`))) ?? null
}

// Student top bar: Home, Registration, My Room, Payments, Requests, Family Day.
export const studentNav = [
  { label: 'Home', to: '/student', end: true },
  { label: 'Registration', to: '/student/applications', match: ['/student/apply', '/student/roommate-invitation', '/student/round-2-offer'] },
  { label: 'My room', to: '/student/room' },
  { label: 'Payments', to: '/student/invoices' },
  { label: 'Requests', to: '/student/requests' },
  { label: 'Family Day', to: '/student/family-days' },
]

// Phone width: Home, My Room, Payments, Activity (Registration and Requests), as on Android.
export const studentTabs = [
  { label: 'Home', icon: House, to: '/student', end: true },
  { label: 'My room', icon: Bed, to: '/student/room' },
  { label: 'Payments', icon: CreditCard, to: '/student/invoices' },
  {
    label: 'Activity',
    icon: FileText,
    to: '/student/applications',
    match: ['/student/apply', '/student/roommate-invitation', '/student/round-2-offer', '/student/requests', '/student/family-days'],
  },
]

export const backOffice = {
  staff: {
    portal: 'Staff portal',
    roleTitle: 'Block staff',
    sections: [
      {
        items: [
          { label: 'Today', icon: LayoutDashboard, to: '/staff', end: true },
          { label: 'My schedule', icon: CalendarDays, to: '/staff/schedule' },
        ],
      },
      {
        title: 'Check-in & Check-out',
        items: [
          { label: 'Check-in', icon: LogIn, to: '/staff/check-in', end: true },
          { label: 'Check-in inventories', icon: ClipboardList, to: '/staff/check-in/inventories' },
          { label: 'Check-out', icon: LogOut, to: '/staff/check-out' },
        ],
      },
      {
        title: 'Residents',
        items: [
          { label: 'Students', icon: GraduationCap, to: '/staff/students' },
          { label: 'Term transition', icon: CalendarClock, to: '/staff/next-term' },
          {
            label: 'Moves',
            icon: Repeat,
            to: '/staff/room-changes',
            tabs: [
              { label: 'Room changes and swaps', to: '/staff/room-changes' },
              { label: 'Room transfers', to: '/staff/moves' },
            ],
          },
        ],
      },
      {
        title: 'Rooms',
        items: [
          { label: 'Rooms and beds', icon: Building, to: '/staff/inventory', match: ['/staff/rooms'] },
          { label: 'Door codes', icon: KeyRound, to: '/staff/door-codes' },
          { label: 'Furniture', icon: Package, to: '/staff/furniture' },
        ],
      },
      {
        title: 'Operations',
        items: [
          { label: 'Maintenance', icon: Wrench, to: '/staff/maintenance' },
          { label: 'Maintenance levels', icon: ListOrdered, to: '/staff/maintenance-levels' },
          { label: 'Inspections', icon: ClipboardCheck, to: '/staff/inspections' },
          { label: 'Final reports', icon: ScrollText, to: '/staff/final-reports' },
          { label: 'Meter readings', icon: Gauge, to: '/staff/meter-readings' },
          {
            label: 'Family Days',
            icon: HeartHandshake,
            to: '/staff/family-days',
            tabs: [
              { label: 'Family Days', to: '/staff/family-days' },
              { label: 'Family Day statistics', to: '/staff/family-day-stats' },
            ],
          },
          { label: 'Announcements', icon: Megaphone, to: '/staff/announcements' },
        ],
      },
    ],
  },
  manager: {
    portal: 'Manager portal',
    roleTitle: 'Dormitory Manager',
    sections: [
      { items: [{ label: 'Overview', icon: LayoutDashboard, to: '/manager', end: true }] },
      {
        title: 'Registration',
        items: [
          { label: 'Period requests', icon: ClipboardList, to: '/manager/term-requests' },
          { label: 'Term dashboard', icon: CalendarRange, to: '/manager/terms' },
          { label: 'Applications', icon: FileText, to: '/manager/applications' },
          { label: 'Assignment', icon: Layers, to: '/manager/assignment' },
        ],
      },
      {
        title: 'Residents',
        items: [
          {
            label: 'Students',
            icon: GraduationCap,
            to: '/manager/students',
            tabs: [
              { label: 'Students', to: '/manager/students' },
              { label: 'Import student list', to: '/manager/student-import' },
              { label: 'Erasure requests', to: '/manager/erasure-requests' },
            ],
          },
          { label: 'Reconciliation', icon: FileSearch, to: '/manager/reconciliation' },
          { label: 'Term transition', icon: CalendarClock, to: '/manager/next-term' },
          {
            label: 'Decisions',
            icon: Check,
            to: '/manager/approvals',
            tabs: [
              { label: 'Decisions', to: '/manager/approvals' },
              { label: 'Terminations', to: '/manager/terminations' },
              { label: 'Check-out charges', to: '/manager/approvals/check-out-charges' },
            ],
          },
          {
            label: 'Moves',
            icon: Repeat,
            to: '/manager/room-changes',
            tabs: [
              { label: 'Room changes and swaps', to: '/manager/room-changes' },
              { label: 'Room transfers', to: '/manager/moves' },
            ],
          },
        ],
      },
      {
        title: 'Finance',
        items: [
          {
            label: 'Payments',
            icon: HandCoins,
            to: '/manager/payment-claims',
            tabs: [
              { label: 'Payment confirmations', to: '/manager/payment-claims' },
              { label: 'Payments', to: '/manager/payments' },
              { label: 'Collections and refunds', to: '/manager/finance' },
            ],
          },
        ],
      },
      {
        title: 'Operations',
        items: [
          { label: 'Maintenance', icon: Wrench, to: '/manager/maintenance' },
          { label: 'Maintenance levels', icon: ListOrdered, to: '/manager/maintenance-levels' },
          { label: 'Inspection schedules', icon: ClipboardCheck, to: '/manager/inspections' },
          { label: 'Final reports', icon: ScrollText, to: '/manager/final-reports' },
          { label: 'Check-in inventories', icon: ClipboardList, to: '/manager/check-in/inventories' },
          {
            label: 'Family Days',
            icon: HeartHandshake,
            to: '/manager/family-days',
            tabs: [
              { label: 'Family Days', to: '/manager/family-days' },
              { label: 'Family Day statistics', to: '/manager/family-day-stats' },
            ],
          },
          { label: 'Announcements', icon: Megaphone, to: '/manager/announcements' },
          {
            label: 'Block settings',
            icon: Settings,
            to: '/manager/block-settings',
            tabs: [
              { label: 'House rules', to: '/manager/block-settings' },
              { label: 'Routing and timers', to: '/manager/routing-rules' },
            ],
          },
        ],
      },
      {
        title: 'Inventory',
        items: [
          { label: 'Rooms and beds', icon: Building, to: '/manager/inventory', match: ['/manager/rooms'] },
          { label: 'Room tiers by term', icon: Layers, to: '/manager/room-classes' },
          { label: 'Furniture', icon: Package, to: '/manager/furniture' },
          { label: 'Door codes', icon: KeyRound, to: '/manager/door-codes' },
        ],
      },
      {
        title: 'People',
        items: [
          {
            label: 'Staff',
            icon: Users,
            to: '/manager/staff',
            tabs: [
              { label: 'Staff and workload', to: '/manager/staff' },
              { label: 'Work schedule', to: '/manager/staff-schedule' },
              { label: 'Staff accounts', to: '/manager/staff-accounts' },
              { label: 'Staff activity', to: '/manager/staff-activity' },
            ],
          },
        ],
      },
      {
        title: 'Reports',
        items: [
          {
            label: 'Reports',
            icon: ChartColumn,
            to: '/manager/reports',
            tabs: [
              { label: 'Block reports', to: '/manager/reports' },
              { label: 'Occupancy', to: '/manager/reports/occupancy' },
              { label: 'Finance', to: '/manager/reports/financial' },
            ],
          },
        ],
      },
    ],
  },
  admin: {
    portal: 'Admin console',
    roleTitle: 'Administrator',
    sections: [
      { items: [{ label: 'Overview', icon: LayoutDashboard, to: '/admin', end: true }] },
      {
        title: 'Registration periods',
        items: [
          { label: 'Requests', icon: ClipboardList, to: '/admin/term-requests' },
          { label: 'Terms', icon: Calendar, to: '/admin/terms' },
        ],
      },
      {
        title: 'Prices and fees',
        items: [
          {
            label: 'Room types and tiers',
            icon: Bed,
            to: '/admin/room-types',
            tabs: [
              { label: 'Room types', to: '/admin/room-types' },
              { label: 'Room tiers', to: '/admin/room-classes' },
            ],
          },
        ],
      },
      {
        title: 'Rules',
        items: [
          { label: 'Who may apply', icon: CircleCheck, to: '/admin/eligibility' },
          { label: 'Roommate matching', icon: Users, to: '/admin/matching' },
          { label: 'Refunds, penalties and terminations', icon: Scale, to: '/admin/refunds' },
          { label: 'Inspection checklists', icon: ClipboardCheck, to: '/admin/inspection-checklists' },
          { label: 'Maintenance levels', icon: ListOrdered, to: '/admin/maintenance-levels' },
        ],
      },
      {
        title: 'Notifications',
        items: [
          {
            label: 'Notifications',
            icon: Bell,
            to: '/admin/notifications',
            tabs: [
              { label: 'Notification texts', to: '/admin/notifications' },
              { label: 'Send email', to: '/admin/notifications/send' },
              { label: 'Announcements', to: '/admin/announcements' },
            ],
          },
        ],
      },
      {
        title: 'System',
        items: [
          { label: 'Buildings and rooms', icon: Building, to: '/admin/buildings' },
          { label: 'Furniture types', icon: Package, to: '/admin/furniture-types' },
          { label: 'Users and roles', icon: User, to: '/admin/users' },
          {
            label: 'Students',
            icon: GraduationCap,
            to: '/admin/students',
            tabs: [
              { label: 'Students', to: '/admin/students' },
              { label: 'Import student list', to: '/admin/student-import' },
            ],
          },
          { label: 'System parameters', icon: SlidersHorizontal, to: '/admin/system-parameters' },
          { label: 'Demo data', icon: RotateCcw, to: '/admin/demo' },
          { label: 'Audit log', icon: ScrollText, to: '/admin/audit-log' },
          { label: 'System health', icon: Activity, to: '/admin/system-health' },
        ],
      },
    ],
  },
}
