import { useState } from 'react'
import { Link } from 'react-router-dom'
import { Gauge, Landmark, Truck, Vault, Wallet, Zap, type LucideIcon } from 'lucide-react'
import { useTranslation } from 'react-i18next'
import type { Shift } from '../../../types/shift'
import type { TankStock } from '../../../api/inventoryApi'
import { useAuthStore } from '../../../store/authStore'
import { canPerformAction } from '../../../permissions/permissions'
import OpenShiftModal from '../../shifts/OpenShiftModal'
import { RecordDeliveryModal } from '../../inventory/record-delivery/RecordDeliveryModal'

type QuickActionId = 'openShift' | 'dipCheck' | 'recordDelivery' | 'cashEntry' | 'recordSettlement' | 'bankDeposit'

// Owners and admins run the shift floor through their managers, so they get only the money and stock entries
const ACTIONS_BY_VARIANT: Record<'manager' | 'owner', QuickActionId[]> = {
  manager: ['openShift', 'dipCheck', 'recordDelivery', 'cashEntry', 'recordSettlement', 'bankDeposit'],
  owner:   ['recordSettlement', 'recordDelivery', 'bankDeposit'],
}

const ACTION_PERMISSION: Record<QuickActionId, string> = {
  openShift:        'shift:open',
  dipCheck:         'inventory:record-dip-check',
  recordDelivery:   'inventory:record-delivery',
  cashEntry:        'cash:record-event',
  recordSettlement: 'settlement:write',
  bankDeposit:      'cash:manage-safe',
}

interface QuickActionsProps {
  pumpId: number
  activeShifts: Shift[]
  tanks: TankStock[]
  variant: 'manager' | 'owner'
}

/** Shortcuts to the day's routine entries; each shows only when the signed-in role may do it. */
export function QuickActions({ pumpId, activeShifts, tanks, variant }: QuickActionsProps) {
  const { t } = useTranslation(['dashboard', 'common'])
  const role = useAuthStore((state) => state.user?.role)
  const [openShiftVisible, setOpenShiftVisible] = useState(false)
  const [deliveryVisible, setDeliveryVisible] = useState(false)

  const allowedActions = ACTIONS_BY_VARIANT[variant].filter(action => canPerformAction(ACTION_PERMISSION[action], role))
  if (allowedActions.length === 0) return null

  const renderAction = (action: QuickActionId) => {
    switch (action) {
      case 'openShift':
        return <QuickActionButton key={action} icon={Zap} label={t('manager.openShift')} onClick={() => setOpenShiftVisible(true)} />
      case 'dipCheck':
        return <QuickActionLink key={action} icon={Gauge} label={t('manager.dipCheck')} to="/dashboard/inventory" />
      case 'recordDelivery':
        return <QuickActionButton key={action} icon={Truck} label={t('manager.recordDelivery')} onClick={() => setDeliveryVisible(true)} disabled={tanks.length === 0} />
      case 'cashEntry':
        return <QuickActionLink key={action} icon={Wallet} label={t('manager.cashEntry')} to="/dashboard/cash" />
      case 'recordSettlement':
        return <QuickActionLink key={action} icon={Landmark} label={t('manager.recordSettlement')} to="/dashboard/settlements?action=record-settlement" />
      case 'bankDeposit':
        return <QuickActionLink key={action} icon={Vault} label={t('manager.bankDeposit')} to="/dashboard/cash?tab=safe&action=bank-deposit" />
    }
  }

  return (
    <section aria-labelledby="quick-actions-heading">
      <h2 id="quick-actions-heading" className="sr-only">{t('manager.quickActions')}</h2>
      <div className="grid grid-cols-2 gap-3 sm:grid-cols-3">
        {allowedActions.map(renderAction)}
      </div>

      {openShiftVisible && (
        <OpenShiftModal pumpId={pumpId} activeShifts={activeShifts} onClose={() => setOpenShiftVisible(false)} />
      )}
      {deliveryVisible && (
        <RecordDeliveryModal
          pumpId={pumpId}
          tanks={tanks}
          isOwnerOrAdmin={canPerformAction('cost:view', role)}
          canSetBillTotal
          onClose={() => setDeliveryVisible(false)}
        />
      )}
    </section>
  )
}

// English labels stay on one line in .ui-btn; the longer shortcut labels need to wrap in a half-width tile
const QUICK_ACTION_CLASS = 'ui-btn ui-btn-secondary min-h-14 w-full justify-start gap-2 whitespace-normal text-left text-sm font-semibold'

function QuickActionButton({ icon: Icon, label, onClick, disabled = false }: {
  icon: LucideIcon; label: string; onClick: () => void; disabled?: boolean
}) {
  return (
    <button type="button" onClick={onClick} disabled={disabled} className={`${QUICK_ACTION_CLASS} disabled:opacity-50`}>
      <Icon size={18} strokeWidth={2} className="shrink-0" aria-hidden="true" />
      {label}
    </button>
  )
}

function QuickActionLink({ icon: Icon, label, to }: { icon: LucideIcon; label: string; to: string }) {
  return (
    <Link to={to} className={QUICK_ACTION_CLASS}>
      <Icon size={18} strokeWidth={2} className="shrink-0" aria-hidden="true" />
      {label}
    </Link>
  )
}
