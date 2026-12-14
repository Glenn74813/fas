import { Box, CircularProgress, CssBaseline, ThemeProvider, Typography } from '@mui/material'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { lazy, Suspense } from 'react'
import { BrowserRouter, Navigate, Route, Routes } from 'react-router'
import { Layout } from './app/Layout'
import { SessionProvider } from './app/session'
import { theme } from './app/theme'
import { HomePage } from './pages/HomePage'
import { NotificationsPage } from './pages/NotificationsPage' // also used by the app bar

// Pages load on first visit, so the first screen doesn't wait for every module (MP §21 performance).
const AccessPage = lazy(() => import('./pages/AccessPage').then((x) => ({ default: x.AccessPage })))
const MyAccountabilityPage = lazy(() => import('./pages/PropertyOps').then((x) => ({ default: x.MyAccountabilityPage })))
const AdHocReportsPage = lazy(() => import('./pages/AdHocReportsPage').then((x) => ({ default: x.AdHocReportsPage })))
const TransactionInquiryPage = lazy(() => import('./pages/TransactionInquiryPage').then((x) => ({ default: x.TransactionInquiryPage })))
const ManagementReportsPage = lazy(() => import('./pages/ManagementReportsPage').then((x) => ({ default: x.ManagementReportsPage })))
const IntegrationsPage = lazy(() => import('./pages/IntegrationsPage').then((x) => ({ default: x.IntegrationsPage })))
const OperationsPage = lazy(() => import('./pages/OperationsPage').then((x) => ({ default: x.OperationsPage })))
const RecordsRetentionPage = lazy(() => import('./pages/RecordsRetentionPage').then((x) => ({ default: x.RecordsRetentionPage })))
const PaymentRequestsPage = lazy(() => import('./pages/PaymentRequestsPage').then((x) => ({ default: x.PaymentRequestsPage })))
const ProfilePage = lazy(() => import('./pages/ProfilePage').then((x) => ({ default: x.ProfilePage })))
const AlertsPage = lazy(() => import('./pages/AlertsPage').then((x) => ({ default: x.AlertsPage })))
const AssistantPage = lazy(() => import('./pages/AssistantPage').then((x) => ({ default: x.AssistantPage })))
const NotificationSettingsPage = lazy(() => import('./pages/NotificationSettingsPage').then((x) => ({ default: x.NotificationSettingsPage })))
const NotificationDeliveryPage = lazy(() => import('./pages/NotificationDeliveryPage').then((x) => ({ default: x.NotificationDeliveryPage })))
const ValidationRulesPage = lazy(() => import('./pages/ValidationRulesPage').then((x) => ({ default: x.ValidationRulesPage })))
const DocumentTemplatesPage = lazy(() => import('./pages/DocumentTemplatesPage').then((x) => ({ default: x.DocumentTemplatesPage })))
const TemplatesPage = lazy(() => import('./pages/TemplatesPage').then((x) => ({ default: x.TemplatesPage })))
const CostAllocationPage = lazy(() => import('./pages/CostAllocationPage').then((x) => ({ default: x.CostAllocationPage })))
const ForeignCurrencyPage = lazy(() => import('./pages/ForeignCurrencyPage').then((x) => ({ default: x.ForeignCurrencyPage })))
const ExpenseSchedulesPage = lazy(() => import('./pages/ExpenseSchedulesPage').then((x) => ({ default: x.ExpenseSchedulesPage })))
const ApLedgerPage = lazy(() => import('./pages/ApLedgerPage').then((x) => ({ default: x.ApLedgerPage })))
const SupplierConfirmationsPage = lazy(() => import('./pages/SupplierConfirmationsPage').then((x) => ({ default: x.SupplierConfirmationsPage })))
const AuditPage = lazy(() => import('./pages/AuditPage').then((x) => ({ default: x.AuditPage })))
const PayablesPage = lazy(() => import('./pages/PayablesPage').then((x) => ({ default: x.PayablesPage })))
const PaymentProcessingPage = lazy(() => import('./pages/PaymentProcessingPage').then((x) => ({ default: x.PaymentProcessingPage })))
const TaxCompliancePage = lazy(() => import('./pages/TaxCompliancePage').then((x) => ({ default: x.TaxCompliancePage })))
const ChecksPage = lazy(() => import('./pages/ChecksPage').then((x) => ({ default: x.ChecksPage })))
const BankReconPage = lazy(() => import('./pages/BankReconPage').then((x) => ({ default: x.BankReconPage })))
const PettyCashPage = lazy(() => import('./pages/PettyCashPage').then((x) => ({ default: x.PettyCashPage })))
const ReceivablesPage = lazy(() => import('./pages/ReceivablesPage').then((x) => ({ default: x.ReceivablesPage })))
const EmployeeReceivablesPage = lazy(() => import('./pages/EmployeeReceivablesPage').then((x) => ({ default: x.EmployeeReceivablesPage })))
const BillingPage = lazy(() => import('./pages/BillingPage').then((x) => ({ default: x.BillingPage })))
const PropertyPage = lazy(() => import('./pages/PropertyPage').then((x) => ({ default: x.PropertyPage })))
const InventoryPage = lazy(() => import('./pages/InventoryPage').then((x) => ({ default: x.InventoryPage })))
const ProcurementPage = lazy(() => import('./pages/ProcurementPage').then((x) => ({ default: x.ProcurementPage })))
const RevenuePage = lazy(() => import('./pages/RevenuePage').then((x) => ({ default: x.RevenuePage })))
const CashPage = lazy(() => import('./pages/CashPage').then((x) => ({ default: x.CashPage })))
const PostingRulesPage = lazy(() => import('./pages/PostingRulesPage').then((x) => ({ default: x.PostingRulesPage })))
const BudgetPage = lazy(() => import('./pages/BudgetPage').then((x) => ({ default: x.BudgetPage })))
const ChartOfAccountsPage = lazy(() => import('./pages/ChartOfAccountsPage').then((x) => ({ default: x.ChartOfAccountsPage })))
const RecurringJournalsPage = lazy(() => import('./pages/RecurringJournalsPage').then((x) => ({ default: x.RecurringJournalsPage })))
const StatementsPage = lazy(() => import('./pages/StatementsPage').then((x) => ({ default: x.StatementsPage })))
const DatedReportsPage = lazy(() => import('./pages/DatedReportsPage').then((x) => ({ default: x.DatedReportsPage })))
const PfrsPage = lazy(() => import('./pages/PfrsPage').then((x) => ({ default: x.PfrsPage })))
const SuppliersPage = lazy(() => import('./pages/SuppliersPage').then((x) => ({ default: x.SuppliersPage })))
const JournalsPage = lazy(() => import('./pages/JournalsPage').then((x) => ({ default: x.JournalsPage })))
const LedgerPage = lazy(() => import('./pages/LedgerPage').then((x) => ({ default: x.LedgerPage })))
const PeriodsPage = lazy(() => import('./pages/PeriodsPage').then((x) => ({ default: x.PeriodsPage })))
const CoaFindingsPage = lazy(() => import('./pages/CoaFindingsPage').then((x) => ({ default: x.CoaFindingsPage })))
const CashPositionPage = lazy(() => import('./pages/CashPositionPage').then((x) => ({ default: x.CashPositionPage })))
const CheckPreparationPage = lazy(() => import('./pages/CheckPreparationPage').then((x) => ({ default: x.CheckPreparationPage })))
const CashCheckReportsPage = lazy(() => import('./pages/CashCheckReportsPage').then((x) => ({ default: x.CashCheckReportsPage })))
const CashExceptionsPage = lazy(() => import('./pages/CashExceptionsPage').then((x) => ({ default: x.CashExceptionsPage })))
const PropertyLossesPage = lazy(() => import('./pages/PropertyLossesPage').then((x) => ({ default: x.PropertyLossesPage })))
const DelegationsPage = lazy(() => import('./pages/DelegationsPage').then((x) => ({ default: x.DelegationsPage })))
const ImportsPage = lazy(() => import('./pages/ImportsPage').then((x) => ({ default: x.ImportsPage })))
const TasksPage = lazy(() => import('./pages/TasksPage').then((x) => ({ default: x.TasksPage })))
const WorkflowPage = lazy(() => import('./pages/WorkflowPage').then((x) => ({ default: x.WorkflowPage })))
const BusinessCalendarPage = lazy(() => import('./pages/BusinessCalendarPage').then((x) => ({ default: x.BusinessCalendarPage })))
const SlaReportPage = lazy(() => import('./pages/SlaReportPage').then((x) => ({ default: x.SlaReportPage })))
const ConfigPage = lazy(() => import('./pages/ConfigPage').then((x) => ({ default: x.ConfigPage })))
const NumberingPage = lazy(() => import('./pages/NumberingPage').then((x) => ({ default: x.NumberingPage })))
const OrgStructurePage = lazy(() => import('./pages/OrgStructurePage').then((x) => ({ default: x.OrgStructurePage })))

const queryClient = new QueryClient({
  defaultOptions: {
    // Never retry state changes; retry reads once (authorization failures are not transient).
    queries: { retry: (count, error) => count < 1 && !(error instanceof Error && 'status' in error && (error as { status: number }).status < 500) },
    mutations: { retry: false },
  },
})

function Loading() {
  return (
    <Box sx={{ display: 'grid', placeItems: 'center', minHeight: '100vh', gap: 2 }}>
      <CircularProgress aria-label="Loading" />
      <Typography variant="body2">Signing in…</Typography>
    </Box>
  )
}

export function App() {
  return (
    <ThemeProvider theme={theme}>
      <CssBaseline />
      <QueryClientProvider client={queryClient}>
        <SessionProvider fallback={<Loading />}>
          <BrowserRouter>
            <Suspense fallback={<Box sx={{ display: 'grid', placeItems: 'center', minHeight: '50vh' }}><CircularProgress aria-label="Loading page" /></Box>}>
            <Routes>
              <Route element={<Layout />}>
                <Route index element={<HomePage />} />
                <Route path="journals" element={<JournalsPage />} />
                <Route path="ledgers" element={<LedgerPage />} />
                <Route path="statements" element={<StatementsPage />} />
                <Route path="coa-statements" element={<Navigate to="/statements?tab=coa" replace />} />
                <Route path="financial-reports" element={<DatedReportsPage />} />
                <Route path="pfrs" element={<PfrsPage />} />
                <Route path="recurring-journals" element={<RecurringJournalsPage />} />
                <Route path="cash" element={<CashPage />} />
                <Route path="payables" element={<PayablesPage />} />
                <Route path="payment-processing" element={<PaymentProcessingPage />} />
                <Route path="tax-compliance" element={<TaxCompliancePage />} />
                <Route path="checks" element={<ChecksPage />} />
                <Route path="bank-reconciliation" element={<BankReconPage />} />
                <Route path="petty-cash" element={<PettyCashPage />} />
                <Route path="receivables" element={<ReceivablesPage />} />
                <Route path="revenue" element={<RevenuePage />} />
                <Route path="procurement" element={<ProcurementPage />} />
                <Route path="inventory" element={<InventoryPage />} />
                <Route path="property" element={<PropertyPage />} />
                <Route path="property-losses" element={<PropertyLossesPage />} />
                <Route path="coa-findings" element={<CoaFindingsPage />} />
                <Route path="cash-exceptions" element={<CashExceptionsPage />} />
                <Route path="cash-check-reports" element={<CashCheckReportsPage />} />
                <Route path="cash-position" element={<CashPositionPage />} />
                <Route path="check-preparation" element={<CheckPreparationPage />} />
                <Route path="billing" element={<BillingPage />} />
                <Route path="employee-receivables" element={<EmployeeReceivablesPage />} />
                <Route path="posting-rules" element={<PostingRulesPage />} />
                <Route path="budget" element={<BudgetPage />} />
                <Route path="suppliers" element={<SuppliersPage />} />
                <Route path="accounts" element={<ChartOfAccountsPage />} />
                <Route path="periods" element={<PeriodsPage />} />
                <Route path="organization" element={<OrgStructurePage />} />
                <Route path="access" element={<AccessPage />} />
                <Route path="configuration" element={<ConfigPage />} />
                <Route path="numbering" element={<NumberingPage />} />
                <Route path="audit" element={<AuditPage />} />
                <Route path="integrations" element={<IntegrationsPage />} />
                <Route path="operations" element={<OperationsPage />} />
                <Route path="records-retention" element={<RecordsRetentionPage />} />
                <Route path="payment-requests" element={<PaymentRequestsPage />} />
                <Route path="expense-schedules" element={<ExpenseSchedulesPage />} />
                <Route path="ap-ledger" element={<ApLedgerPage />} />
                <Route path="supplier-confirmations" element={<SupplierConfirmationsPage />} />
                <Route path="foreign-currency" element={<ForeignCurrencyPage />} />
                <Route path="cost-allocation" element={<CostAllocationPage />} />
                <Route path="document-templates" element={<DocumentTemplatesPage />} />
                <Route path="templates" element={<TemplatesPage />} />
                <Route path="validation-rules" element={<ValidationRulesPage />} />
                <Route path="alerts" element={<AlertsPage />} />
                <Route path="assistant" element={<AssistantPage />} />
                <Route path="profile" element={<ProfilePage />} />
                <Route path="management-reports" element={<ManagementReportsPage />} />
                <Route path="adhoc-reports" element={<AdHocReportsPage />} />
                <Route path="transaction-inquiry" element={<TransactionInquiryPage />} />
                <Route path="my-accountability" element={<MyAccountabilityPage />} />
                <Route path="tasks" element={<TasksPage />} />
                <Route path="notifications" element={<NotificationsPage />} />
                <Route path="notifications/settings" element={<NotificationSettingsPage />} />
                <Route path="notification-delivery" element={<NotificationDeliveryPage />} />
                <Route path="imports" element={<ImportsPage />} />
                <Route path="workflow" element={<WorkflowPage />} />
                <Route path="business-calendar" element={<BusinessCalendarPage />} />
                <Route path="approval-sla" element={<SlaReportPage />} />
                <Route path="delegations" element={<DelegationsPage />} />
                <Route path="*" element={<Navigate to="/" replace />} />
              </Route>
            </Routes>
            </Suspense>
          </BrowserRouter>
        </SessionProvider>
      </QueryClientProvider>
    </ThemeProvider>
  )
}
