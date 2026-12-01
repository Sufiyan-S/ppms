import { Link } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import type { Shift } from '../../../types/shift'
import { useAuthStore } from '../../../store/authStore'
import { roleLabel } from '../../../constants/labels'
import { MoneyText } from '../../../components/AmountText'
import { StatusBadge } from '../../../components/StatusBadge'
import { shiftStatusBadge } from '../../../components/statusBadges'
import { useNow } from '../../../hooks/useNow'
import { RefreshIndicator } from '../../../components/RefreshIndicator'
import { PageHeader } from '../../../components/layout/PageHeader'
import { PageSection } from '../../../components/layout/PageSection'
import { timeOpen } from './overviewFormat'

interface ManagerHeaderProps {
  pumpName: string | undefined
}

export function ManagerHeader({ pumpName }: ManagerHeaderProps) {
  const { t } = useTranslation(['dashboard', 'common'])
  const user = useAuthStore((state) => state.user)
  return (
    <PageHeader
      title={pumpName ?? t('common:notices.noPumpTitle')}
      description={`${user?.fullName ?? ''} · ${roleLabel(user?.role)}`}
    />
  )
}

interface OpenShiftsLiveProps {
  shifts: Shift[]
  isFetching: boolean
  dataUpdatedAt: number
}

export function OpenShiftsLive({ shifts, isFetching, dataUpdatedAt }: OpenShiftsLiveProps) {
  const { t } = useTranslation(['dashboard', 'common'])
  const now = useNow(30_000)
  return (
    <PageSection
      title={t('manager.openShifts')}
      titleMeta={<RefreshIndicator isFetching={isFetching} dataUpdatedAt={dataUpdatedAt} />}
      flush
    >
      {shifts.length === 0 ? (
        <p className="px-5 py-4 text-sm text-ink-3">{t('manager.noneOpen')}</p>
      ) : (
        <ul className="divide-y divide-border">
          {shifts.map((shift) => {
            const creditTotal = shift.creditEntries
              .filter((entry) => entry.voidStatus === 'ACTIVE')
              .reduce((sum, entry) => sum + entry.amount, 0)
            const isOverdue = shift.status === 'OPEN_OVERDUE'
            return (
              <li key={shift.id}>
                <Link to="/dashboard/shifts" className="flex min-h-12 items-center gap-3 px-5 py-3 text-sm hover:bg-surface-sunken">
                  <span className="min-w-0 flex-1 text-ink">
                    <span className="font-semibold">{shift.operatorName}</span>
                    {' · '}{shift.duName ?? `DU ${shift.duNumber}`}
                    {' · '}{t('manager.openFor', { duration: timeOpen(shift.actualStartTime, now) })}
                    {' · '}<MoneyText value={creditTotal} /> {t('manager.credit')}
                  </span>
                  {isOverdue && (
                    <StatusBadge {...shiftStatusBadge(shift.status)} className="shrink-0" />
                  )}
                </Link>
              </li>
            )
          })}
        </ul>
      )}
    </PageSection>
  )
}
