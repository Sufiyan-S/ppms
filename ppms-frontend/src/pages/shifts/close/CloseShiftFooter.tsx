import { useTranslation } from 'react-i18next'
import { LoadingButton } from '../../../components/LoadingButton'

export interface SaveCountAction {
  canSave: boolean
  isSaving: boolean
  onSave: () => void
}

interface Props {
  canReview: boolean
  isHandover?: boolean
  /** The "Still needed" list that says why Review is not available yet. */
  stillNeededId: string
  onCancel: () => void
  /** Set while the blind count is still to be saved: it takes the place of Review. */
  saveCount?: SaveCountAction
}

export function CloseShiftFooter({ canReview, isHandover = false, stillNeededId, onCancel, saveCount }: Props) {
  const { t } = useTranslation(['shifts', 'common'])
  const primaryClass = 'ui-btn-primary flex-[2] sm:min-w-40 sm:flex-none'
  return (
    <div className="flex gap-3 sm:justify-end">
      <button type="button" onClick={onCancel} className="ui-btn ui-btn-secondary flex-1 sm:flex-none">
        {t('common:actions.cancel')}
      </button>
      {saveCount ? (
        <LoadingButton type="button" onClick={saveCount.onSave} disabled={!saveCount.canSave}
          isLoading={saveCount.isSaving} loadingLabel={t('blindCount.saving')} className={primaryClass}>
          {t('close.footer.saveCount')}
        </LoadingButton>
      ) : (
        <button type="submit" disabled={!canReview} aria-describedby={canReview ? undefined : stillNeededId}
          className={`ui-btn ${primaryClass}`}>
          {isHandover ? t('close.footer.reviewHandover') : t('close.footer.reviewClose')}
        </button>
      )}
    </div>
  )
}
