import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'
import type { TankStock } from '../../../api/inventoryApi'
import { useAuthStore } from '../../../store/authStore'
import { renderWithProviders } from '../../../test/renderWithProviders'
import type { UserRole } from '../../../types/auth'
import { QuickActions } from './QuickActions'

vi.mock('../../shifts/OpenShiftModal', () => ({ default: () => <div role="dialog" aria-label="Open shift form" /> }))
vi.mock('../../inventory/record-delivery/RecordDeliveryModal', () => ({
  RecordDeliveryModal: () => <div role="dialog" aria-label="Delivery form" />,
}))

const tank = { tankId: 1, tankIdentifier: 'T1', fuelType: 'PETROL', lowStock: false, stockPercentage: 50 } as TankStock

function renderQuickActions(role: UserRole, variant: 'manager' | 'owner', tanks: TankStock[] = [tank]) {
  useAuthStore.setState({ user: { userId: 1, fullName: 'Meena', role, assignedPumpId: 4 }, isAuthenticated: true })
  return renderWithProviders(<QuickActions pumpId={4} activeShifts={[]} tanks={tanks} variant={variant} />)
}

describe('QuickActions', () => {
  it('gives an owner the settlement, delivery and bank deposit shortcuts only', () => {
    renderQuickActions('OWNER', 'owner')

    expect(screen.getByRole('link', { name: 'Record settlement (amount credited)' }))
      .toHaveAttribute('href', '/dashboard/settlements?action=record-settlement')
    expect(screen.getByRole('button', { name: 'Record delivery' })).toBeEnabled()
    expect(screen.getByRole('link', { name: 'Bank deposit' }))
      .toHaveAttribute('href', '/dashboard/cash?tab=safe&action=bank-deposit')
    expect(screen.queryByRole('button', { name: 'Open shift' })).not.toBeInTheDocument()
    expect(screen.queryByRole('link', { name: 'Cash entry' })).not.toBeInTheDocument()
  })

  it('gives a manager the shift-floor shortcuts plus settlement and bank deposit, with one delivery button', () => {
    renderQuickActions('MANAGER', 'manager')

    expect(screen.getByRole('button', { name: 'Open shift' })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Dip check' })).toHaveAttribute('href', '/dashboard/inventory')
    expect(screen.getAllByRole('button', { name: 'Record delivery' })).toHaveLength(1)
    expect(screen.getByRole('link', { name: 'Cash entry' })).toHaveAttribute('href', '/dashboard/cash')
    expect(screen.getByRole('link', { name: 'Record settlement (amount credited)' })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Bank deposit' })).toBeInTheDocument()
  })

  it('shows an accountant none of the shortcuts', () => {
    renderQuickActions('ACCOUNTANT', 'manager')

    expect(screen.queryByRole('link')).not.toBeInTheDocument()
    expect(screen.queryByRole('button')).not.toBeInTheDocument()
  })

  it('opens the delivery form in place, and keeps it shut while the pump has no tanks', async () => {
    const user = userEvent.setup()
    const { unmount } = renderQuickActions('ADMIN', 'owner', [])
    expect(screen.getByRole('button', { name: 'Record delivery' })).toBeDisabled()
    unmount()

    renderQuickActions('ADMIN', 'owner')
    await user.click(screen.getByRole('button', { name: 'Record delivery' }))
    expect(screen.getByRole('dialog', { name: 'Delivery form' })).toBeInTheDocument()
  })
})
