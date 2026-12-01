import { useTranslation } from 'react-i18next'
import { Modal } from '../../../components/Modal'

interface Props {
  onConfirm: () => void
  onCancel: () => void
}

/** Asked before a blind count is saved, because the count cannot be changed afterwards. */
export function SaveBlindCountDialog({ onConfirm, onCancel }: Props) {
  const { t } = useTranslation(['shifts', 'common'])
  return (
    <Modal
      title={t('blindCount.confirmTitle')}
      tone="warning"
      size="sm"
      onClose={onCancel}
      footer={
        <>
          <button type="button" data-autofocus onClick={onCancel} className="ui-btn ui-btn-secondary">
            {t('common:actions.cancel')}
          </button>
          <button type="button" onClick={onConfirm} className="ui-btn ui-btn-primary">{t('blindCount.save')}</button>
        </>
      }
    >
      <p className="text-sm text-ink-2">{t('blindCount.lockedNote')}</p>
    </Modal>
  )
}
