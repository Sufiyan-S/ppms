import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { FormField } from '../../../components/FormField'
import { NumericInput } from '../../../components/NumericInput'
import { formatDecimal } from '../../../utils/format'

export interface TestLitresNozzle {
  nozzleId: number
  label: string
  /** Null until the closing reading is typed. */
  meterLitres: number | null
  invalid: boolean
}

/**
 * Litres each nozzle dispensed for its daily test and poured back into the tank. They are not charged and stay in
 * stock; above the pump's limit a note is needed. Kept behind a link until asked for or a nozzle has some.
 */
export function TestLitresFields({
  nozzles, values, onChange, testVolume, maxTestLitres, noteNeeded, note, onNoteChange,
}: {
  nozzles: TestLitresNozzle[]
  values: Record<number, string>
  onChange: (nozzleId: number, value: string) => void
  testVolume?: number
  maxTestLitres?: number
  noteNeeded: boolean
  note: string
  onNoteChange: (note: string) => void
}) {
  const { t } = useTranslation('shifts')
  const [expanded, setExpanded] = useState(false)
  const canFill = testVolume !== undefined && testVolume > 0
  const anyEntered = Object.values(values).some((value) => value !== '' && Number(value) !== 0)

  if (!expanded && !anyEntered) {
    return (
      <button type="button" className="ui-text-action mt-3" aria-expanded={false} onClick={() => setExpanded(true)}>
        {t('testLitres.show')}
      </button>
    )
  }

  return (
    <div className="mt-3 rounded-lg border border-border px-3 py-2">
      <div className="flex items-center justify-between gap-2">
        <h4 className="text-sm font-medium text-ink">{t('testLitres.title')}</h4>
        {!anyEntered && (
          <button type="button" className="ui-text-action" aria-expanded onClick={() => setExpanded(false)}>
            {t('testLitres.hide')}
          </button>
        )}
      </div>
      <p className="mt-1 text-xs text-ink-3">{t('testLitres.explanation')}</p>
      {canFill && (
        <button type="button" className="ui-btn ui-btn-secondary ui-btn-compact mt-2"
          onClick={() => nozzles.forEach((nozzle) => onChange(nozzle.nozzleId, String(testVolume)))}>
          {t('testLitres.fillAll', { litres: formatDecimal(testVolume) })}
        </button>
      )}
      <div className="mt-2 grid gap-2 sm:grid-cols-2 lg:grid-cols-3">
        {nozzles.map((nozzle) => (
          <FormField key={nozzle.nozzleId} label={t('testLitres.nozzleLabel', { label: nozzle.label })}
            error={nozzle.invalid ? t('testLitres.aboveMeter', { litres: formatDecimal(nozzle.meterLitres ?? 0) }) : undefined}
            help={nozzle.meterLitres !== null && !nozzle.invalid && (Number(values[nozzle.nozzleId]) || 0) > 0
              ? t('testLitres.soldHelp', {
                  sold: formatDecimal(Math.max(0, nozzle.meterLitres - Number(values[nozzle.nozzleId]))),
                })
              : undefined}>
            <NumericInput min="0" step="0.01" unit="L" placeholder="0" value={values[nozzle.nozzleId] ?? ''}
              onChange={(e) => onChange(nozzle.nozzleId, e.target.value)} />
          </FormField>
        ))}
      </div>
      {noteNeeded && (
        <FormField className="mt-3" label={t('testLitres.noteLabel', { litres: formatDecimal(maxTestLitres ?? 0) })}>
          <textarea rows={2} maxLength={500} value={note} onChange={(e) => onNoteChange(e.target.value)} />
        </FormField>
      )}
    </div>
  )
}
