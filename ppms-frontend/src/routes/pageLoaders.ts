import { loadNamespaces } from '../i18n'
import type { AppNamespace } from '../i18n/languages'

/** Loads the page and its translations together, so the page never renders before its text is there. */
function withTranslations<Page>(loadPage: () => Promise<Page>, namespaces: readonly AppNamespace[]): () => Promise<Page> {
  return () => Promise.all([loadPage(), loadNamespaces(namespaces)]).then(([page]) => page)
}

export const pageLoaders = {
  login:          withTranslations(() => import('../pages/auth/LoginPage'), ['auth', 'dayclose', 'enums', 'errors']),
  forgotPassword: withTranslations(() => import('../pages/auth/ForgotPasswordPage'), ['auth', 'dayclose', 'enums', 'errors']),
  resetPassword:  withTranslations(() => import('../pages/auth/ResetPasswordPage'), ['auth', 'dayclose', 'enums', 'errors']),
  changePassword: withTranslations(() => import('../pages/auth/ChangePasswordRequiredPage'), ['auth', 'dayclose', 'enums', 'errors']),
  creditBalancePortal: withTranslations(() => import('../pages/portal/CreditBalancePortalPage'), ['auth', 'enums', 'errors', 'portal']),
  dashboard:      withTranslations(() => import('../pages/dashboard/DashboardPage'), ['auth', 'dayclose', 'enums', 'errors', 'notifications']),
  overview:       withTranslations(() => import('../pages/dashboard/OverviewPage'), ['dashboard', 'dayclose', 'enums', 'errors', 'inventory', 'shifts', 'suppliers']),
  approvals:      withTranslations(() => import('../pages/approvals/ApprovalsPage'), ['approvals', 'dayclose', 'enums', 'errors']),
  dayClose:       withTranslations(() => import('../pages/dayclose/DayClosePage'), ['dayclose', 'enums', 'errors']),
  myShift:        withTranslations(() => import('../pages/shifts/MyShiftPage'), ['cash', 'credit', 'dayclose', 'enums', 'errors', 'shifts']),
  shifts:         withTranslations(() => import('../pages/shifts/ShiftsPage'), ['cash', 'credit', 'dayclose', 'enums', 'errors', 'shifts']),
  shiftPlanning:  withTranslations(() => import('../pages/shifts/ShiftPlanningPage'), ['dayclose', 'enums', 'errors', 'shifts']),
  setup:          withTranslations(() => import('../pages/setup/SetupPage'), ['auth', 'collections', 'credit', 'dayclose', 'enums', 'errors', 'inventory', 'setup']),
  inventory:      withTranslations(() => import('../pages/inventory/InventoryPage'), ['dayclose', 'enums', 'errors', 'inventory', 'suppliers']),
  credit:         withTranslations(() => import('../pages/credit/CreditPage'), ['collections', 'credit', 'dayclose', 'enums', 'errors']),
  balanceSheets:  withTranslations(() => import('../pages/balancesheet/BalanceSheetPage'), ['balancesheet', 'dayclose', 'enums', 'errors']),
  reports:        withTranslations(() => import('../pages/reports/ReportsPage'), ['dayclose', 'enums', 'errors', 'reports']),
  radar:          withTranslations(() => import('../pages/radar/RadarPage'), ['dayclose', 'enums', 'errors', 'radar']),
  superAdmin:     withTranslations(() => import('../pages/superadmin/SuperAdminPage'), ['auth', 'dayclose', 'enums', 'errors', 'superadmin']),
  expenses:       withTranslations(() => import('../pages/expenses/ExpensesPage'), ['dayclose', 'enums', 'errors', 'expenses']),
  documents:      withTranslations(() => import('../pages/documents/DocumentsPage'), ['dayclose', 'documents', 'enums', 'errors']),
  cash:           withTranslations(() => import('../pages/cash/CashDrawerPage'), ['cash', 'dayclose', 'enums', 'errors']),
  calibration:    withTranslations(() => import('../pages/calibration/CalibrationPage'), ['calibration', 'dayclose', 'enums', 'errors']),
  audit:          withTranslations(() => import('../pages/audit/AuditLogPage'), ['audit', 'dayclose', 'enums', 'errors']),
  payroll:        withTranslations(() => import('../pages/payroll/PayrollPage'), ['dayclose', 'enums', 'errors', 'payroll']),
  ancillary:      withTranslations(() => import('../pages/ancillary/AncillaryProductsPage'), ['ancillary', 'credit', 'dayclose', 'enums', 'errors', 'shifts']),
  settlements:    withTranslations(() => import('../pages/settlements/PaymentSettlementsPage'), ['dayclose', 'enums', 'errors', 'settlements']),
  suppliers:      withTranslations(() => import('../pages/suppliers/SuppliersPage'), ['dayclose', 'enums', 'errors', 'suppliers']),
  bankReconciliation: withTranslations(() => import('../pages/reconciliation/BankReconciliationPage'), ['dayclose', 'enums', 'errors', 'reconciliation']),
  monthClose:     withTranslations(() => import('../pages/monthclose/MonthClosePage'), ['dayclose', 'enums', 'errors']),
  notifications:  withTranslations(() => import('../pages/notifications/NotificationsPage'), ['dayclose', 'enums', 'errors', 'notifications']),
}

const PAGE_BY_PATH: Record<string, keyof typeof pageLoaders> = {
  '/dashboard':                'overview',
  '/dashboard/approvals':      'approvals',
  '/dashboard/day-close':      'dayClose',
  '/dashboard/my-shift':       'myShift',
  '/dashboard/shifts':         'shifts',
  '/dashboard/shift-planning': 'shiftPlanning',
  '/dashboard/inventory':      'inventory',
  '/dashboard/credit':         'credit',
  '/dashboard/expenses':       'expenses',
  '/dashboard/documents':      'documents',
  '/dashboard/cash':           'cash',
  '/dashboard/calibration':    'calibration',
  '/dashboard/payroll':        'payroll',
  '/dashboard/ancillary':      'ancillary',
  '/dashboard/audit':          'audit',
  '/dashboard/settlements':    'settlements',
  '/dashboard/suppliers':      'suppliers',
  '/dashboard/bank-reconciliation': 'bankReconciliation',
  '/dashboard/month-close':    'monthClose',
  '/dashboard/notifications':  'notifications',
  '/dashboard/balance-sheets': 'balanceSheets',
  '/dashboard/reports':        'reports',
  '/dashboard/radar':          'radar',
  '/dashboard/setup':          'setup',
  '/super-admin':              'superAdmin',
}

/** Starts downloading the layout and landing page chunks while login finishes, so the first screen appears sooner. */
export function prefetchLandingPage(path: string) {
  const page = PAGE_BY_PATH[path]
  if (!page) return
  const pages: Array<keyof typeof pageLoaders> = path.startsWith('/dashboard') ? ['dashboard', page] : [page]
  for (const name of pages) {
    pageLoaders[name]().catch((error: unknown) => {
      console.warn('Could not prefetch the landing page; it will load when opened.', error)
    })
  }
}
