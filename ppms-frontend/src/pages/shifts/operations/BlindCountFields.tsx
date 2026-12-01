import { useTranslation } from 'react-i18next'
import { CashCountField } from '../../../components/cash/CashCountField'
import { PaymentField } from '../close/CloseShiftFields'
import type { BlindCountEntry } from './useBlindCount'

/** The blind count inputs. Nothing here hints at what the shift should have taken. */
export function BlindCountFields({ entry }: { entry: BlindCountEntry }) {
  const { t } = useTranslation(['shifts', 'common'])
  return (
    <>
      <p className="text-sm text-ink-2">{t('blindCount.help')}</p>
      <CashCountField label={t('close.payment.cashInBag')} amount={entry.cash} onAmountChange={entry.setCash}
        counts={entry.cashCounts} onCountsChange={entry.setCashCounts} />
      <div className="grid grid-cols-1 gap-3 sm:grid-cols-3">
        <PaymentField label={t('close.payment.upi')} value={entry.upi} onChange={entry.setUpi} />
        <PaymentField label={t('close.payment.card')} value={entry.card} onChange={entry.setCard} />
        <PaymentField label={t('close.payment.fleetCard')} value={entry.fleetCard} onChange={entry.setFleetCard} />
      </div>
      {entry.error && <p role="alert" className="ui-alert ui-alert-danger">{entry.error}</p>}
    </>
  )
}
