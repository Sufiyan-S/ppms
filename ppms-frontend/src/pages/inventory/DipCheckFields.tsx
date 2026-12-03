import { AlertTriangle, Check } from 'lucide-react'
import { useTranslation } from 'react-i18next'
import { SearchableSelect } from '../../components/SearchableSelect'
import { NumericInput } from '../../components/NumericInput'
import { FormField } from '../../components/FormField'
import { LiveFigures } from '../../components/LiveFigures'
import type { LiveFigure } from '../../components/LiveFigures'
import { LitresText } from '../../components/AmountText'
import { StatusBadge } from '../../components/StatusBadge'
import { formatNumberIn } from '../../i18n/format'
import { codeLabel } from '../../constants/labels'
import { FormGrid, FormGridFullRow } from '../../components/layout/FormGrid'
import { dipCheckFigures, varianceKind } from './dipCheckFigures'
import type { DipCheckForm } from './useDipCheckForm'

function VarianceResult({ variance, tolerance }: { variance: number | null; tolerance: number }) {
  const { t } = useTranslation(['inventory', 'common'])
  if (variance === null) return <LitresText value={null} />
  const kind = varianceKind(variance, tolerance)
  const badge = kind === 'within'
    ? <StatusBadge tone="ok" icon={Check} label={t('dipCheck.withinTolerance')} />
    : kind === 'surplus'
      ? <StatusBadge tone="warn" icon={AlertTriangle} label={t('dipCheck.surplus')} />
      : <StatusBadge tone="bad" icon={AlertTriangle} label={t('dipCheck.shortage')} />
  return (
    <span className="inline-flex flex-wrap items-center justify-end gap-2">
      <LitresText value={variance} showSign />
      {badge}
    </span>
  )
}

/** The dip check's fields, laid out as rows of the caller's FormGrid. */
export function DipCheckFields({ form, focusFirst = false }: { form: DipCheckForm; focusFirst?: boolean }) {
  const { t } = useTranslation(['inventory', 'common'])
  const { tank, openShiftNozzles, meterReadings, testLitres, measured } = form
  const { soldOnOpenShifts, expectedStock, variance } =
    dipCheckFigures(tank.currentStock, openShiftNozzles, meterReadings, measured, testLitres)
  const varianceBeyondTolerance = variance !== null && varianceKind(variance, tank.dipTolerance) !== 'within'

  const figures: LiveFigure[] = [
    { label: t('dipCheck.figures.bookStock'), value: <LitresText value={tank.currentStock} /> },
    ...(openShiftNozzles.length > 0 ? [
      { label: t('dipCheck.figures.soldOnOpenShifts'), value: <LitresText value={soldOnOpenShifts} /> },
      { label: t('dipCheck.figures.expectedStock'), value: <LitresText value={expectedStock} /> },
    ] : []),
    { label: t('dipCheck.figures.measured'), value: <LitresText value={measured === '' ? null : Number(measured)} /> },
    { label: t('dipCheck.figures.variance'), value: <VarianceResult variance={variance} tolerance={tank.dipTolerance} />, isResult: true },
  ]

  return (
    <>
      <FormField label={t('dipCheck.dipstickReading')} help={t('dipCheck.noBackdate')}>
        <NumericInput
          required
          step="0.001"
          min="0"
          unit="L"
          value={measured}
          onChange={e => form.setMeasured(e.target.value)}
          data-autofocus={focusFirst || undefined}
        />
      </FormField>

      <div>
        <span className="ui-label">
          {t('dipCheck.checkedBy')} <span className="text-ink-3">{t('common:fields.optionalSuffix')}</span>
        </span>
        <SearchableSelect label={t('dipCheck.checkedBy')}
          value={form.checkedByUserId}
          onChange={v => form.setCheckedByUserId(v)}
          placeholder={t('dipCheck.selectOperator')}
          options={form.staff.map(s => ({
            value: String(s.id),
            label: t('dipCheck.staffOption', { name: s.fullName, role: codeLabel(s.role) }),
          }))}
        />
      </div>

      {form.openShiftNozzlesLoading ? (
        <FormGridFullRow><p className="text-xs text-ink-3">{t('dipCheck.checkingShifts')}</p></FormGridFullRow>
      ) : openShiftNozzles.length > 0 && (
        <fieldset className="ui-form-grid__full">
          <legend className="text-sm font-semibold text-ink">{t('dipCheck.meterReadings')}</legend>
          <p className="mt-1 mb-3 text-xs text-ink-3">{t('dipCheck.openShiftNote')} {t('dipCheck.testLitresHelp')}</p>
          {openShiftNozzles.map(n => (
            <fieldset key={n.nozzleId} className="mt-3 first-of-type:mt-0">
              <legend className="mb-2 text-sm font-medium text-ink">
                {n.duName
                  ? t('dipCheck.nozzleNameWithDu', { number: n.nozzleNumber, du: n.duName })
                  : t('dipCheck.nozzleName', { number: n.nozzleNumber })}
              </legend>
              <FormGrid>
                <FormField
                  label={t('dipCheck.meterReading')}
                  help={t('dipCheck.openedAt', { reading: formatNumberIn(n.openingReading, { maximumFractionDigits: 3 }) })}
                >
                  <NumericInput
                    required
                    step="0.001"
                    min="0"
                    unit="L"
                    value={meterReadings[n.nozzleId] ?? ''}
                    onChange={e => form.setMeterReadings(prev => ({ ...prev, [n.nozzleId]: e.target.value }))}
                  />
                </FormField>
                <FormField label={<>{t('dipCheck.testLitres')} <span className="text-ink-3">{t('common:fields.optionalSuffix')}</span></>}>
                  <NumericInput
                    step="0.01"
                    min="0"
                    unit="L"
                    placeholder="0"
                    value={testLitres[n.nozzleId] ?? ''}
                    onChange={e => form.setTestLitres(prev => ({ ...prev, [n.nozzleId]: e.target.value }))}
                  />
                </FormField>
              </FormGrid>
            </fieldset>
          ))}
        </fieldset>
      )}

      <FormGridFullRow>
        <LiveFigures label={t('dipCheck.figures.label')} figures={figures} />
      </FormGridFullRow>

      {varianceBeyondTolerance && (
        <FormGridFullRow>
          <p className="ui-help mt-0">{t('dipCheck.confirmVarianceHelp', { tolerance: tank.dipTolerance })}</p>
          <label className="ui-check-row">
            <input type="checkbox" checked={form.varianceConfirmed} onChange={e => form.setVarianceConfirmed(e.target.checked)} />
            {t('dipCheck.confirmVariance', { litres: measured })}
          </label>
        </FormGridFullRow>
      )}

      <FormGridFullRow>
        <FormField label={<>{t('common:fields.notes')} <span className="text-ink-3">{t('common:fields.optionalSuffix')}</span></>}>
          <input type="text" value={form.notes} onChange={e => form.setNotes(e.target.value)} />
        </FormField>
      </FormGridFullRow>
    </>
  )
}
