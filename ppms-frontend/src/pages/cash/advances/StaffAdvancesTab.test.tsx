import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { staffAdvanceApi } from '../../../api/staffAdvanceApi'
import type { StaffAdvance } from '../../../api/staffAdvanceApi'
import { renderWithProviders } from '../../../test/renderWithProviders'
import { StaffAdvancesTab } from './StaffAdvancesTab'

vi.mock('../../../api/staffAdvanceApi', () => ({ staffAdvanceApi: { list: vi.fn(), give: vi.fn(), void: vi.fn() } }))
vi.mock('../../../api/userApi', () => ({ userApi: { getStaff: vi.fn().mockResolvedValue([
  { id: 7, fullName: 'Asha', role: 'ACCOUNTANT' },
]) } }))

const advance = (overrides: Partial<StaffAdvance>): StaffAdvance => ({
  id: 1, staffUserId: 7, staffName: 'Asha', amount: 1500, advanceDate: '2026-11-20', note: null, recovered: 0,
  outstanding: 1500, status: 'ACTIVE', givenByName: 'Mgr', voidReason: null, voidedAt: null, createdAt: '2026-11-20T05:00:00Z',
  ...overrides,
})

describe('StaffAdvancesTab', () => {
  beforeEach(() => {
    vi.mocked(staffAdvanceApi.list).mockResolvedValue({
      advances: [advance({ id: 1 }), advance({ id: 2, staffName: 'Bala', staffUserId: 8, recovered: 800, outstanding: 700 })],
      outstandingByStaff: [{ staffUserId: 7, staffName: 'Asha', outstanding: 1500 }, { staffUserId: 8, staffName: 'Bala', outstanding: 700 }],
    })
    vi.mocked(staffAdvanceApi.void).mockResolvedValue(advance({ status: 'VOIDED', outstanding: 0 }))
  })

  it('shows what each person still owes and offers void only on an advance payroll has not touched', async () => {
    renderWithProviders(<StaffAdvancesTab pumpId={3} />)

    const owed = await screen.findByRole('region', { name: 'Still to recover' })
    expect(within(owed).getByText('Asha')).toBeInTheDocument()
    expect(owed).toHaveTextContent('₹700.00')
    expect(screen.getAllByRole('button', { name: 'Void' })).toHaveLength(1)
  })

  it('voids an advance with a reason', async () => {
    const user = userEvent.setup()
    renderWithProviders(<StaffAdvancesTab pumpId={3} />)

    await user.click(await screen.findByRole('button', { name: 'Void' }))
    const dialog = screen.getByRole('dialog', { name: 'Void advance' })
    await user.type(within(dialog).getByRole('textbox'), 'Given by mistake')
    await user.click(within(dialog).getByRole('button', { name: 'Void' }))

    expect(staffAdvanceApi.void).toHaveBeenCalledWith(3, 1, 'Given by mistake')
  })

  it('sends the same key when the same advance is given again after a failure', async () => {
    const user = userEvent.setup()
    vi.mocked(staffAdvanceApi.give).mockRejectedValueOnce(new Error('timeout')).mockResolvedValueOnce(advance({ id: 3 }))
    renderWithProviders(<StaffAdvancesTab pumpId={3} />)

    await user.click(await screen.findByRole('button', { name: 'Give advance' }))
    const dialog = screen.getByRole('dialog', { name: 'Give a cash advance' })
    await within(dialog).findByRole('option', { name: 'Asha' })
    await user.selectOptions(within(dialog).getByRole('combobox'), '7')
    await user.type(within(dialog).getByRole('spinbutton'), '500')
    await user.click(within(dialog).getByRole('button', { name: 'Give advance' }))
    await within(dialog).findByRole('alert')
    await user.click(within(dialog).getByRole('button', { name: 'Give advance' }))

    await vi.waitFor(() => expect(staffAdvanceApi.give).toHaveBeenCalledTimes(2))
    const [first, second] = vi.mocked(staffAdvanceApi.give).mock.calls
    expect(first[1]).toEqual(expect.objectContaining({ staffUserId: 7, amount: 500 }))
    expect(second[2]).toBe(first[2])
    expect(first[2]).toMatch(/^[0-9a-f]{32}$/)
  })
})
