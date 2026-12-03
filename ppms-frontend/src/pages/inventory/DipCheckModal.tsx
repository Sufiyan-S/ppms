import { useId, useState } from 'react'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { inventoryApi } from '../../api/inventoryApi'
import type { TankStock } from '../../api/inventoryApi'
import { SearchableSelect } from '../../components/SearchableSelect'
import { Modal } from '../../components/Modal'
import { parseApiError } from '../../utils/apiError'
import { LoadingButton } from '../../components/LoadingButton'
import { StillNeeded } from '../../components/StillNeeded'
import { useToastStore } from '../../store/toastStore'
import { codeLabel } from '../../constants/labels'
import { FormGrid, FormGridFullRow } from '../../components/layout/FormGrid'
import { DipCheckFields } from './DipCheckFields'
import { useDipCheckForm } from './useDipCheckForm'

export function DipCheckModal({
  pumpId,
  tank,
  tanks = [],
  onTankChange,
  onClose,
}: {
  pumpId: number
  tank: TankStock
  /** With onTankChange, shows a tank picker when the pump has more than one tank. */
  tanks?: TankStock[]
  onTankChange?: (tankId: number) => void
  onClose: () => void
}) {
  const { t } = useTranslation(['inventory', 'common'])
  const queryClient = useQueryClient()
  const { addToast } = useToastStore()
  const stillNeededId = useId()
  const [error, setError] = useState<string | null>(null)
  const dipCheck = useDipCheckForm(pumpId, tank)
  const { openShiftNozzles, openShiftNozzlesLoading, stillNeeded } = dipCheck

  const mutation = useMutation({
    mutationFn: () => inventoryApi.recordDipCheck(pumpId, dipCheck.request()),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['tankStocks', pumpId] })
      queryClient.invalidateQueries({ queryKey: ['dipChecks', pumpId] })
      addToast(t('dipCheck.saved', { tank: tank.tankIdentifier }), 'success')
      onClose()
    },
    onError: (err) => {
      setError(parseApiError(err, t('dipCheck.failed')))
      queryClient.invalidateQueries({ queryKey: ['openShiftNozzles', pumpId, tank.tankId] })
    },
  })

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault()
    setError(null)
    if (!dipCheck.measured) { setError(t('dipCheck.measuredRequired')); return }
    if (dipCheck.missingReadingCount > 0) { setError(t('dipCheck.meterReadingsRequired')); return }
    mutation.mutate()
  }

  return (
    <Modal
      title={t('dipCheck.title')}
      subtitle={`${tank.tankIdentifier} · ${codeLabel(tank.fuelType)}`}
      tone="info"
      size="md-wide"
      onClose={onClose}
      closeOnBackdropClick
      fullScreenOnPhone={openShiftNozzles.length > 0}
      canClose={!mutation.isPending}
      onSubmit={handleSubmit}
      bodyClassName="space-y-4"
      footer={<>
        <StillNeeded id={stillNeededId} items={stillNeeded} />
        <button type="button" onClick={onClose} className="ui-btn ui-btn-secondary">
          {t('common:actions.cancel')}
        </button>
        <LoadingButton
          type="submit"
          isLoading={mutation.isPending}
          loadingLabel={t('dipCheck.saving')}
          disabled={openShiftNozzlesLoading || stillNeeded.length > 0}
          aria-describedby={!openShiftNozzlesLoading && stillNeeded.length > 0 ? stillNeededId : undefined}
          className="ui-btn-primary"
        >
          {t('dipCheck.save')}
        </LoadingButton>
      </>}
    >
      <FormGrid>
        {onTankChange && tanks.length > 1 && (
          <FormGridFullRow>
            <span className="ui-label">{t('dipCheck.tank')}</span>
            <SearchableSelect label={t('dipCheck.tank')}
              value={String(tank.tankId)}
              onChange={v => onTankChange(Number(v))}
              options={tanks.map(option => ({ value: String(option.tankId), label: `${option.tankIdentifier} · ${codeLabel(option.fuelType)}` }))}
            />
          </FormGridFullRow>
        )}

        <DipCheckFields form={dipCheck} focusFirst />

        {error && <FormGridFullRow><p role="alert" className="ui-alert ui-alert-danger">{error}</p></FormGridFullRow>}
      </FormGrid>
    </Modal>
  )
}
