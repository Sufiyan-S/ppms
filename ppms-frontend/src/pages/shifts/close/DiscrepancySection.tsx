import { useId } from 'react'
import { TriangleAlert } from 'lucide-react'
import { useTranslation } from 'react-i18next'
import { fmt } from '../components/creditRow'

interface Props {
  diff: number
  canRoundOff: boolean
  onRoundOff: () => void
  reason: string
  onReasonChange: (reason: string) => void
}

export function DiscrepancySection({ diff, canRoundOff, onRoundOff, reason, onReasonChange }: Props) {
  const { t } = useTranslation(['shifts', 'common'])
  const reasonId = useId()
  const isShort = diff < 0
  const reasonMissing = reason.trim().length === 0
  return (
    <div className={`rounded-card border px-3 py-2.5 space-y-2 ${isShort ? 'border-bad bg-bad-bg' : 'border-warn bg-warn-bg'}`}>
      <div className="flex flex-wrap items-center justify-between gap-2">
        <p className={`inline-flex items-center gap-1.5 text-sm font-semibold ${isShort ? 'text-bad' : 'text-warn'}`}>
          <TriangleAlert size={14} strokeWidth={2} aria-hidden="true" className="shrink-0" />
          {isShort ? t('close.discrepancy.short', { amount: fmt(Math.abs(diff)) }) : t('close.discrepancy.excess', { amount: fmt(diff) })}
        </p>
        {canRoundOff && (
          <button
            type="button"
            onClick={onRoundOff}
            className="ui-btn ui-btn-secondary ui-btn-compact shrink-0"
            title={t('close.discrepancy.roundOffTitle', { amount: fmt(Math.abs(diff)) })}
          >
            {t('close.discrepancy.roundOff', { amount: fmt(Math.abs(diff)) })}
          </button>
        )}
      </div>
      <div className="flex items-center gap-2">
        <label htmlFor={reasonId} className="shrink-0 text-xs font-semibold text-ink-2">{t('common:fields.reason')}</label>
        <textarea id={reasonId} value={reason} onChange={(e) => onReasonChange(e.target.value)}
          rows={1}
          required
          aria-invalid={reasonMissing || undefined}
          placeholder={t('close.discrepancy.reasonPlaceholder')}
          className="resize-none field-sizing-content text-sm"
        />
      </div>
    </div>
  )
}
