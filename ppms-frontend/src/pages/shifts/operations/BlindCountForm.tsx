import { useTranslation } from 'react-i18next'
import type { Shift } from '../../../types/shift'
import { LoadingButton } from '../../../components/LoadingButton'
import { BlindCountFields } from './BlindCountFields'
import { useBlindCount } from './useBlindCount'

interface Props {
  shift: Shift
  onCounted: (shift: Shift) => void
}

/** The blind count on its own, with its own save button. Once saved the count is locked; the close must use it. */
export function BlindCountForm({ shift, onCounted }: Props) {
  const { t } = useTranslation(['shifts', 'common'])
  const entry = useBlindCount(shift, onCounted)

  return (
    <div className="space-y-4">
      <BlindCountFields entry={entry} />
      <p className="text-xs text-ink-3">{t('blindCount.lockedNote')}</p>
      <LoadingButton type="button" onClick={entry.save} disabled={!entry.anyEntered}
        isLoading={entry.isSaving} loadingLabel={t('blindCount.saving')} className="ui-btn-primary min-h-11">
        {t('blindCount.save')}
      </LoadingButton>
    </div>
  )
}
