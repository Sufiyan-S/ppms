import { useTranslation } from 'react-i18next'
import { LoadingButton } from '../../../components/LoadingButton'

interface Props {
  message: string
  isSubmitting: boolean
  onConfirm: () => void
}

/** The server found more litres on a nozzle than its tank holds; the user checks the readings or confirms them. */
export function LargeLitresConfirmation({ message, isSubmitting, onConfirm }: Props) {
  const { t } = useTranslation('shifts')
  return (
    <section role="alert" aria-label={t('largeLitres.title')} className="ui-alert ui-alert-danger space-y-2 text-sm">
      <p className="font-semibold">{t('largeLitres.title')}</p>
      <p>{message}</p>
      <LoadingButton type="button" onClick={onConfirm} isLoading={isSubmitting}
        loadingLabel={t('largeLitres.confirming')} className="ui-btn-primary">
        {t('largeLitres.confirm')}
      </LoadingButton>
    </section>
  )
}
