import { useQuery } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { Check, Hourglass, X } from 'lucide-react'
import { dipApi } from '../../../api/dipApi'
import type { MeterAdjustmentStatus, NozzleReadingAdjustmentWithDip } from '../../../api/dipApi'
import { StatusBadge } from '../../../components/StatusBadge'
import type { StatusBadgeSpec } from '../../../components/statusBadges'
import { codeLabel } from '../../../constants/labels'
import { formatNumberIn } from '../../../i18n/format'
import { formatIstDateTime } from '../../../utils/date'
import { formatWithSign } from '../../../utils/format'

const SHOWN_ADJUSTMENTS = 5

const STATUS_BADGE: Record<MeterAdjustmentStatus, Omit<StatusBadgeSpec, 'label'>> = {
  APPLIED: { tone: 'ok', icon: Check },
  PENDING_APPROVAL: { tone: 'warn', icon: Hourglass },
  REJECTED: { tone: 'neutral', icon: X },
}

const reading = (value: number) => formatNumberIn(value, { maximumFractionDigits: 3 })

function AdjustmentLines({ adjustment }: { adjustment: NozzleReadingAdjustmentWithDip }) {
  const { t } = useTranslation('setup')
  const { oldMeterFinalReading, dispensedAfterLastClose, dipCheck } = adjustment
  return <>
    <span className="block font-medium text-ink">
      {codeLabel(adjustment.adjustmentType)}
      {' · '}
      {oldMeterFinalReading === null
        ? t('nozzles.reading.historyChange', { from: reading(adjustment.previousReading), to: reading(adjustment.newReading) })
        : t('nozzles.reading.historyReadings', { oldFinal: reading(oldMeterFinalReading), newStart: reading(adjustment.newReading) })}
    </span>
    {dispensedAfterLastClose !== null && (
      <span className="block font-medium text-ink-2">
        {t('nozzles.reading.historyDispensed', { litres: reading(dispensedAfterLastClose) })}
      </span>
    )}
    {dipCheck && (
      <span className="block text-ink-3">
        {t('nozzles.reading.historyDip', {
          measured: reading(dipCheck.measuredQuantity),
          expected: reading(dipCheck.expectedStock),
          variance: formatWithSign(dipCheck.variance, reading),
        })}
      </span>
    )}
  </>
}

/** The nozzle's latest meter adjustments, with any still waiting for an Owner or Admin. */
export function ReadingAdjustmentHistory({ pumpId, nozzleId }: { pumpId: number; nozzleId: number }) {
  const { t } = useTranslation('setup')
  const { data: adjustments = [] } = useQuery({
    queryKey: ['readingAdjustments', pumpId, nozzleId],
    queryFn: () => dipApi.getAdjustments(pumpId, nozzleId),
  })
  if (adjustments.length === 0) return null

  return (
    <section aria-label={t('nozzles.reading.history')} className="ui-reading-editor__section space-y-2">
      <h4 className="ui-label">{t('nozzles.reading.history')}</h4>
      <ul className="space-y-2">
        {adjustments.slice(0, SHOWN_ADJUSTMENTS).map(adjustment => (
          <li key={adjustment.id} className="flex flex-wrap items-start justify-between gap-2 text-xs">
            <span className="min-w-0">
              <AdjustmentLines adjustment={adjustment} />
              <span className="block text-ink-3">{formatIstDateTime(adjustment.createdAt)}</span>
              <span className="block text-ink-2">{adjustment.reviewReason ?? adjustment.reason}</span>
            </span>
            <StatusBadge {...STATUS_BADGE[adjustment.status ?? 'APPLIED']} label={codeLabel(adjustment.status ?? 'APPLIED')} />
          </li>
        ))}
      </ul>
    </section>
  )
}
