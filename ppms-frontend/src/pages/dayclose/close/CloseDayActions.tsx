import { useId, useState } from 'react'
import { useMutation } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { dayCloseApi } from '../../../api/dayCloseApi'
import type { DayCloseDetail, DayClosePreview } from '../../../api/dayCloseApi'
import { LoadingButton } from '../../../components/LoadingButton'
import { Modal } from '../../../components/Modal'
import { StillNeeded } from '../../../components/StillNeeded'
import { StickyActions } from '../../../components/layout/StickyActions'
import { useToastStore } from '../../../store/toastStore'
import { parseApiError } from '../../../utils/apiError'
import { formatIstDate } from '../../../utils/date'
import { checkText, isLocked } from '../dayCloseText'
import { useRefreshDayCloses } from '../useDayCloses'

interface Props {
  pumpId: number
  preview: DayClosePreview
  canApprove: boolean
  onClosed: (detail: DayCloseDetail) => void
}

/**
 * Close the day, or close and approve it in one step for an owner or admin; disabled until every blocking check is
 * done. Either one first shows the warnings and the shift slots check, as nothing on the day can change once closed.
 */
export function CloseDayActions({ pumpId, preview, canApprove, onClosed }: Props) {
  const { t } = useTranslation('dayclose')
  const { t: tCommon } = useTranslation()
  const stillNeededId = useId()
  const { addToast } = useToastStore()
  const refresh = useRefreshDayCloses(pumpId)
  const [error, setError] = useState<string | null>(null)
  const [confirmingApprove, setConfirmingApprove] = useState<boolean | null>(null)

  const mutation = useMutation({
    mutationFn: (approve: boolean) => dayCloseApi.close(pumpId, preview.businessDate, approve),
    onSuccess: (detail) => {
      setConfirmingApprove(null)
      addToast(t(detail.status === 'APPROVED' ? 'close.closedAndApproved' : 'close.closed', { date: formatIstDate(detail.businessDate) }), 'success')
      onClosed(detail)
    },
    onError: (err: unknown) => {
      setConfirmingApprove(null)
      setError(parseApiError(err, t('close.failed')))
    },
    onSettled: () => refresh(),
  })

  if (isLocked(preview.status)) return null

  const stillNeeded = preview.checks.filter((item) => item.blocking && !item.done).map(checkText)
  const warnings = preview.checks.filter((item) => !item.blocking).map(checkText)
  const shiftSlots = preview.checks.find((item) => item.code === 'SHIFT_SLOTS_NOT_ENDED')
  const disabled = !preview.canClose
  const askToClose = (approve: boolean) => {
    setError(null)
    setConfirmingApprove(approve)
  }

  return (
    <StickyActions className="space-y-2">
      {error && <p role="alert" className="ui-alert ui-alert-danger">{error}</p>}
      <StillNeeded id={stillNeededId} items={stillNeeded} />
      <div className="grid grid-cols-1 gap-2 sm:flex sm:justify-end">
        {canApprove && (
          <LoadingButton type="button" onClick={() => askToClose(true)} disabled={disabled}
            isLoading={mutation.isPending && mutation.variables === true}
            aria-describedby={disabled ? stillNeededId : undefined}
            loadingLabel={t('close.closing')} className="ui-btn-secondary min-h-11">
            {t('close.closeAndApprove')}
          </LoadingButton>
        )}
        <LoadingButton type="button" onClick={() => askToClose(false)} disabled={disabled}
          isLoading={mutation.isPending && mutation.variables === false}
          aria-describedby={disabled ? stillNeededId : undefined}
          loadingLabel={t('close.closing')} className="ui-btn-primary min-h-11">
          {t('close.closeDay', { date: formatIstDate(preview.businessDate) })}
        </LoadingButton>
      </div>
      {confirmingApprove !== null && (
        <Modal title={t('close.confirmTitle', { date: formatIstDate(preview.businessDate) })} subtitle={t('close.confirmSubtitle')}
          tone="warning" size="md" fullScreenOnPhone canClose={!mutation.isPending} onClose={() => setConfirmingApprove(null)}
          bodyClassName="space-y-3"
          footer={
            <>
              <button type="button" onClick={() => setConfirmingApprove(null)} disabled={mutation.isPending}
                className="ui-btn ui-btn-secondary min-h-11">{tCommon('actions.cancel')}</button>
              <LoadingButton type="button" onClick={() => mutation.mutate(confirmingApprove)} isLoading={mutation.isPending}
                loadingLabel={t('close.closing')} className="ui-btn-primary min-h-11">
                {confirmingApprove ? t('close.closeAndApprove') : t('close.closeDay', { date: formatIstDate(preview.businessDate) })}
              </LoadingButton>
            </>
          }
        >
          {shiftSlots && <p className="text-sm text-ink">{checkText(shiftSlots)}</p>}
          <p className="text-sm font-semibold text-ink">{t('checklist.warnings')}</p>
          {warnings.length > 0
            ? <ul className="list-disc space-y-1 pl-5 text-sm text-warn">{warnings.map((warning) => <li key={warning}>{warning}</li>)}</ul>
            : <p className="text-sm text-ink-3">{t('checklist.noWarnings')}</p>}
        </Modal>
      )}
    </StickyActions>
  )
}
