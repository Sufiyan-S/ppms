import { useId, useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { parseApiError } from '../../../utils/apiError'
import { dipApi } from '../../../api/dipApi'
import type { RecordAdjustmentRequest } from '../../../api/dipApi'
import { inventoryApi } from '../../../api/inventoryApi'
import type { TankStock } from '../../../api/inventoryApi'
import type { NozzleDetail } from '../../../types/shift'
import { useToastStore } from '../../../store/toastStore'
import { FUEL_UNIT } from '../../../constants/fuel'
import { codeLabel } from '../../../constants/labels'
import { formatNumberIn } from '../../../i18n/format'
import { unitsSold } from '../../../utils/money'
import { FormField } from '../../../components/FormField'
import { FormGrid } from '../../../components/layout/FormGrid'
import { LiveFigures } from '../../../components/LiveFigures'
import { LoadingButton } from '../../../components/LoadingButton'
import { NumericInput } from '../../../components/NumericInput'
import { StillNeeded } from '../../../components/StillNeeded'
import { canPerformAction } from '../../../permissions/permissions'
import { useAuthStore } from '../../../store/authStore'
import { DipCheckFields } from '../../inventory/DipCheckFields'
import { useDipCheckForm } from '../../inventory/useDipCheckForm'
import { useInvalidateNozzles } from './nozzlePanels'
import { ReadingAdjustmentHistory } from './ReadingAdjustmentHistory'

interface Props {
  pumpId: number
  nozzle: NozzleDetail
  onClose: () => void
}

type MeterChange = RecordAdjustmentRequest['adjustmentType']

/** A meter reset or replacement, with the old meter's final reading and a dip check of the nozzle's tank. */
export function AdjustReadingPanel({ pumpId, nozzle, onClose }: Props) {
  const { t } = useTranslation(['setup', 'common'])
  const { data: tanks, isLoading } = useQuery({
    queryKey: ['tankStocks', pumpId],
    queryFn: () => inventoryApi.getTankStocks(pumpId),
  })
  const tank = tanks?.find(candidate => candidate.tankId === nozzle.tankId) ?? null

  return (
    <div className="px-4 py-3 border-t border-border">
      {tank ? <MeterChangeForm pumpId={pumpId} nozzle={nozzle} tank={tank} onClose={onClose} /> : !isLoading && (
        <div className="ui-reading-editor">
          <p role="alert" className="ui-alert ui-alert-warning text-xs">{t('nozzles.reading.noTank')}</p>
          <div className="ui-reading-editor__actions">
            <button type="button" onClick={onClose} className="ui-btn ui-btn-secondary">{t('common:actions.cancel')}</button>
          </div>
        </div>
      )}
    </div>
  )
}

function MeterChangeForm({ pumpId, nozzle, tank, onClose }: Props & { tank: TankStock }) {
  const { t } = useTranslation(['setup', 'common'])
  const { addToast } = useToastStore()
  const invalidate = useInvalidateNozzles(pumpId)
  const qc = useQueryClient()
  const canApplyAtOnce = canPerformAction('setup:manage', useAuthStore(state => state.user?.role))
  const titleId = useId()
  const stillNeededId = useId()
  const [meterChange, setMeterChange] = useState<MeterChange>('METER_REPLACED')
  const [oldMeterFinalReading, setOldMeterFinalReading] = useState('')
  const [newMeterStartReading, setNewMeterStartReading] = useState('')
  const [newMeterMaxValue, setNewMeterMaxValue] = useState('')
  const [reason, setReason] = useState('')
  const [error, setError] = useState<string | null>(null)
  const dipCheck = useDipCheckForm(pumpId, tank)

  const recordAdjustmentMutation = useMutation({
    mutationFn: (request: RecordAdjustmentRequest) => dipApi.recordAdjustment(pumpId, nozzle.id, request),
    onSuccess: (saved) => {
      onClose()
      addToast(saved.status === 'PENDING_APPROVAL' ? t('nozzles.reading.sentForApproval') : t('nozzles.reading.adjusted'), 'success')
      invalidate()
      qc.invalidateQueries({ queryKey: ['readingAdjustments', pumpId, nozzle.id] })
      qc.invalidateQueries({ queryKey: ['tankStocks', pumpId] })
      qc.invalidateQueries({ queryKey: ['dipChecks', pumpId] })
    },
    onError: (err) => {
      const msg = parseApiError(err, t('nozzles.reading.failed'))
      setError(msg)
      addToast(msg, 'error')
      qc.invalidateQueries({ queryKey: ['openShiftNozzles', pumpId, tank.tankId] })
    },
  })

  const unit = FUEL_UNIT[nozzle.fuelType] ?? 'L'
  const formatReading = (value: number) => `${formatNumberIn(value, { maximumFractionDigits: 3 })} ${unit}`
  const oldFinal = oldMeterFinalReading === '' ? null : Number(oldMeterFinalReading)
  const dispensed = oldFinal === null ? null : unitsSold(nozzle.lastReading, oldFinal, nozzle.maxMeterValue)
  const nextStart = meterChange === 'RESET' ? 0 : newMeterStartReading === '' ? null : Number(newMeterStartReading)

  const submitAdjustment = async (e: React.FormEvent) => {
    e.preventDefault(); setError(null)
    if (oldFinal === null) { setError(t('nozzles.reading.enterOldMeterFinalReading')); return }
    if (dispensed === null) {
      setError(t('nozzles.reading.finalBelowLastReading', { reading: formatReading(nozzle.lastReading) }))
      return
    }
    if (nextStart === null) { setError(t('nozzles.reading.enterNewMeterStartReading')); return }
    if (!reason.trim()) { setError(t('nozzles.reasonRequired')); return }
    await recordAdjustmentMutation.mutateAsync({
      adjustmentType: meterChange,
      oldMeterFinalReading: oldFinal,
      ...(meterChange === 'METER_REPLACED' && {
        newMeterStartReading: nextStart,
        ...(newMeterMaxValue !== '' && { newMeterMaxValue: Number(newMeterMaxValue) }),
      }),
      reason: reason.trim(),
      dipCheck: dipCheck.request(),
    })
  }

  const modeCard = (mode: MeterChange, tone: 'custom' | 'danger') => (
    <button
      type="button"
      aria-pressed={meterChange === mode}
      onClick={() => setMeterChange(mode)}
      className={`ui-reading-editor__mode-card ${meterChange === mode ? `ui-reading-editor__mode-card--active ui-reading-editor__mode-card--${tone}` : ''}`}
    >
      <span className="ui-reading-editor__mode-title">{t(mode === 'RESET' ? 'nozzles.reading.reset' : 'nozzles.reading.replaced')}</span>
      <span className="ui-reading-editor__mode-copy">{t(mode === 'RESET' ? 'nozzles.reading.resetHint' : 'nozzles.reading.replacedHint')}</span>
    </button>
  )

  const submitLabel = !canApplyAtOnce
    ? t('nozzles.reading.requestSubmit')
    : meterChange === 'RESET' ? t('nozzles.reading.resetSubmit') : t('nozzles.reading.replacedSubmit')

  return (
    <form onSubmit={submitAdjustment} aria-labelledby={titleId} className="ui-reading-editor">
      <div className="ui-reading-editor__hero">
        <div>
          <h3 id={titleId} className="ui-title-sm">{t('nozzles.reading.title')}</h3>
          <p className="ui-subtitle mt-1">
            {t('nozzles.reading.context', { number: nozzle.nozzleNumber, fuel: codeLabel(nozzle.fuelType) })}
          </p>
        </div>
      </div>
      <p className="text-xs text-ink-3">
        {t('nozzles.reading.subtitle')} {t('nozzles.reading.activeShiftWarning')}
      </p>
      <fieldset className="ui-reading-editor__section">
        <legend className="ui-label mb-1">{t('nozzles.reading.type')}</legend>
        <div className="ui-reading-editor__mode-grid">
          {modeCard('METER_REPLACED', 'custom')}
          {modeCard('RESET', 'danger')}
        </div>
      </fieldset>
      <FormGrid className="ui-reading-editor__section">
        <FormField label={t('nozzles.reading.oldMeterFinalReading')} help={t('nozzles.reading.oldMeterFinalReadingHelp')}>
          <NumericInput step="0.001" min="0" unit={unit} value={oldMeterFinalReading}
            onChange={(e) => setOldMeterFinalReading(e.target.value)} />
        </FormField>
        {meterChange === 'METER_REPLACED' && <>
          <FormField label={t('nozzles.reading.newMeterStartReading')}>
            <NumericInput step="0.001" min="0" unit={unit} value={newMeterStartReading}
              onChange={(e) => setNewMeterStartReading(e.target.value)} />
          </FormField>
          <FormField
            label={<>{t('nozzles.reading.newMeterMaxValue')} <span className="text-ink-3">{t('common:fields.optionalSuffix')}</span></>}
            help={t('nozzles.reading.newMeterMaxValueHelp')}
          >
            <NumericInput step="0.001" min="0" unit={unit} value={newMeterMaxValue}
              onChange={(e) => setNewMeterMaxValue(e.target.value)} />
          </FormField>
        </>}
      </FormGrid>
      {meterChange === 'RESET' && (
        <p role="note" className="ui-alert ui-alert-danger text-xs">
          {t('nozzles.reading.resetWarningBefore', { number: nozzle.nozzleNumber })} <strong>0</strong>{t('nozzles.reading.resetWarningAfter')}
        </p>
      )}
      <LiveFigures
        label={t('nozzles.reading.changeSummary')}
        figures={[
          { label: t('nozzles.reading.lastClosedReading'), value: formatReading(nozzle.lastReading) },
          { label: t('nozzles.reading.nextShiftStartsAt'), value: nextStart === null ? '—' : formatReading(nextStart) },
          {
            label: t('nozzles.reading.dispensedAfterLastClose'),
            value: dispensed === null ? '—' : formatReading(dispensed),
            isResult: true,
          },
        ]}
      />
      <fieldset className="ui-reading-editor__section">
        <legend className="ui-label mb-1">{t('nozzles.reading.dipCheck')}</legend>
        <p className="mb-2 text-xs text-ink-3">{t('nozzles.reading.dipCheckHelp', { tank: tank.tankIdentifier })}</p>
        <FormGrid>
          <DipCheckFields form={dipCheck} />
        </FormGrid>
      </fieldset>
      <FormField className="ui-reading-editor__section" label={t('common:fields.reason')} help={t('nozzles.reading.reasonHint')}>
        <input
          type="text"
          value={reason}
          onChange={(e) => setReason(e.target.value)}
          placeholder={t('nozzles.reading.reasonPlaceholder')}
          className="text-sm"
        />
      </FormField>
      {error && <p role="alert" className="ui-error-text">{error}</p>}
      <div className="ui-reading-editor__actions">
        <StillNeeded id={stillNeededId} items={dipCheck.stillNeeded} />
        <LoadingButton
          type="submit"
          isLoading={recordAdjustmentMutation.isPending}
          loadingLabel={t('common:actions.saving')}
          disabled={dipCheck.openShiftNozzlesLoading || dipCheck.stillNeeded.length > 0}
          aria-describedby={dipCheck.stillNeeded.length > 0 ? stillNeededId : undefined}
          className={meterChange === 'RESET' ? 'ui-btn-danger' : 'ui-btn-primary'}
        >
          {submitLabel}
        </LoadingButton>
        <button type="button" onClick={onClose} className="ui-btn ui-btn-secondary">
          {t('common:actions.cancel')}
        </button>
      </div>
      <ReadingAdjustmentHistory pumpId={pumpId} nozzleId={nozzle.id} />
    </form>
  )
}
