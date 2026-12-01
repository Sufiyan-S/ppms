import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { pumpApi } from '../../api/pumpApi'
import { shiftApi } from '../../api/shiftApi'
import { userApi } from '../../api/userApi'
import { cashApi } from '../../api/cashApi'
import { renderWithProviders } from '../../test/renderWithProviders'
import CloseShiftModal from './CloseShiftModal'
import { cashTotalField, endReading, fillShift, operator, shift } from './closeShiftModalTestData'

vi.mock('../../api/pumpApi', () => ({ pumpApi: { getCreditClients: vi.fn(), getMyPumps: vi.fn() } }))
vi.mock('../../api/shiftApi', () => ({
  shiftApi: { closeShift: vi.fn(), createHandover: vi.fn(), voidCreditEntry: vi.fn(), getShift: vi.fn(), recordBlindCount: vi.fn() },
}))
vi.mock('../../api/userApi', () => ({ userApi: { getOperators: vi.fn() } }))
vi.mock('../../api/cashApi', () => ({ cashApi: { getShiftDrops: vi.fn(), confirmDrop: vi.fn(), rejectDrop: vi.fn() } }))

function setupUser() {
  return userEvent.setup({ advanceTimers: vi.advanceTimersByTime })
}

async function passSaveDelay() {
  await act(() => vi.advanceTimersByTimeAsync(500))
}

describe('CloseShiftModal drafts', () => {
  afterEach(() => vi.useRealTimers())

  beforeEach(() => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    vi.mocked(pumpApi.getCreditClients).mockResolvedValue([])
    vi.mocked(pumpApi.getMyPumps).mockResolvedValue([])
    vi.mocked(shiftApi.getShift).mockResolvedValue(shift)
    vi.mocked(cashApi.getShiftDrops).mockResolvedValue([])
    vi.mocked(userApi.getOperators).mockResolvedValue([operator(12, 'Sita')])
  })

  it('saves entries on this device shortly after typing, separately for close and handover', async () => {
    await fillShift('900', setupUser())

    await passSaveDelay()
    expect(localStorage.getItem('ppms_draft:close-shift:11')).not.toBeNull()
    const saved = JSON.parse(localStorage.getItem('ppms_draft:close-shift:11') as string)
    expect(saved.values).toMatchObject({ endReadings: { 21: '1010' }, cash: '900' })
    expect(localStorage.getItem('ppms_draft:handover:11')).toBeNull()
  })

  it('restores saved entries with a notice and clears them on Discard', async () => {
    localStorage.setItem('ppms_draft:close-shift:11', JSON.stringify({
      savedAt: Date.now() - 60_000,
      values: {
        endReadings: { 21: '1010' }, noChangeNozzleIds: [], cash: '700', upi: '', card: '', fleetCard: '',
        discrepancyReason: '',
        handoverDetails: { incomingOperatorId: null, physicalCashVerified: false, meterReadingsVerified: false, notes: '' },
        creditRows: [], submitAttempt: null,
      },
    }))
    const user = setupUser()
    renderWithProviders(<CloseShiftModal shift={shift} onClose={vi.fn()} />)

    expect(screen.getByText(/^Resumed your unsaved entries from \d{2}:\d{2} (am|pm)$/i)).toBeInTheDocument()
    expect(endReading()).toHaveValue(1010)
    expect(screen.getByLabelText('Cash (₹)')).toHaveValue(700)

    await user.click(screen.getByRole('button', { name: 'Discard' }))
    expect(screen.queryByText(/Resumed your unsaved entries/)).not.toBeInTheDocument()
    expect(endReading()).toHaveValue(null)
    expect(screen.getByRole('button', { name: 'Count by notes' })).toBeInTheDocument()
    expect(localStorage.getItem('ppms_draft:close-shift:11')).toBeNull()
  })

  it('restores a cash count made by note in note mode', () => {
    localStorage.setItem('ppms_draft:close-shift:11', JSON.stringify({
      savedAt: Date.now() - 60_000,
      values: {
        endReadings: { 21: '1010' }, noChangeNozzleIds: [], cash: '1000', upi: '', card: '', fleetCard: '',
        cashCounts: { notes500: 2, notes200: 0, notes100: 0, notes50: 0, notes20: 0, notes10: 0, coins: 0 },
        discrepancyReason: '',
        handoverDetails: { incomingOperatorId: null, physicalCashVerified: false, meterReadingsVerified: false, notes: '' },
        creditRows: [], submitAttempt: null,
      },
    }))
    renderWithProviders(<CloseShiftModal shift={shift} onClose={vi.fn()} />)

    expect(screen.getByLabelText('Number of ₹500 notes')).toHaveValue(2)
    expect(screen.getByRole('button', { name: 'Just type the total' })).toBeInTheDocument()
  })

  it('clears the draft once the shift is closed', async () => {
    vi.mocked(shiftApi.closeShift).mockResolvedValue({ ...shift, status: 'CLOSED_BALANCED' })
    const user = await fillShift('1000', setupUser())
    await passSaveDelay()
    expect(localStorage.getItem('ppms_draft:close-shift:11')).not.toBeNull()

    await user.click(screen.getByRole('button', { name: 'Review close' }))
    await user.click(screen.getByRole('button', { name: 'Confirm close' }))
    await screen.findByRole('heading', { name: 'Shift closed' })

    expect(localStorage.getItem('ppms_draft:close-shift:11')).toBeNull()
    await passSaveDelay()
    expect(localStorage.getItem('ppms_draft:close-shift:11')).toBeNull()
  })

  it('still works when the browser refuses storage', async () => {
    const warn = vi.spyOn(console, 'warn').mockImplementation(() => {})
    const setItem = vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => { throw new Error('blocked') })

    await fillShift('1000', setupUser())

    expect(screen.getByText('Balanced')).toBeInTheDocument()
    await passSaveDelay()
    await waitFor(() => expect(warn).toHaveBeenCalledWith(expect.stringContaining('Could not save the draft'), expect.any(Error)))
    setItem.mockRestore()
    warn.mockRestore()
  })

  it('takes the meter readings first with no amounts, then the blind count, and keeps the readings when the count is saved', async () => {
    const user = setupUser()
    const blindShift = { ...shift, blindCountRequired: true, blindCount: null }
    const counted = {
      ...blindShift,
      blindCount: { cashCollected: 900, cashDenominations: null, upiCollected: 100, cardCollected: 0, fleetCardCollected: 0,
        countedAt: '2026-03-15T08:00:00Z', countedByName: 'Ravi' },
    }
    vi.mocked(shiftApi.getShift).mockResolvedValue(blindShift)
    vi.mocked(shiftApi.recordBlindCount).mockResolvedValue(counted)
    renderWithProviders(<CloseShiftModal shift={blindShift} onClose={vi.fn()} />)
    const dialog = screen.getByRole('dialog', { name: 'Close Shift' })
    const sectionTitles = () => within(dialog).getAllByRole('heading', { level: 3 }).map((heading) => heading.textContent)

    expect(sectionTitles()).toEqual(['Meter readings', 'Count the cash'])
    expect(endReading()).toHaveFocus()
    await user.type(endReading(), '1010')
    expect(endReading()).toHaveAccessibleDescription('= 10.00 L')
    expect(within(dialog).queryByText(/₹1,000/)).not.toBeInTheDocument()
    expect(within(dialog).queryByText(/₹100\.00/)).not.toBeInTheDocument()
    expect(within(dialog).queryByText('Total due')).not.toBeInTheDocument()
    expect(dialog.querySelector('.ui-modal-header')).toHaveClass('ui-modal-header--success')
    expect(screen.queryByRole('button', { name: 'Review close' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Save the count' })).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Save count & continue' })).toBeDisabled()

    await user.type(cashTotalField('Cash in bag (₹)'), '900')
    await user.type(screen.getByLabelText('UPI (₹)'), '100')
    vi.mocked(shiftApi.getShift).mockResolvedValue(counted)
    await user.click(screen.getByRole('button', { name: 'Save count & continue' }))
    const confirm = screen.getByRole('dialog', { name: 'Save the count?' })
    expect(within(confirm).getByText('Once saved, the count cannot be changed; the shift closes with it.')).toBeInTheDocument()
    await user.click(within(confirm).getByRole('button', { name: 'Save the count' }))

    expect(shiftApi.recordBlindCount).toHaveBeenCalledWith(3, 11,
      expect.objectContaining({ cashCollected: 900, upiCollected: 100, cardCollected: 0, fleetCardCollected: 0 }))
    expect(await screen.findByRole('region', { name: 'Counted blind' })).toBeInTheDocument()
    expect(screen.queryByRole('dialog', { name: 'Save the count?' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Save count & continue' })).not.toBeInTheDocument()
    expect(endReading()).toHaveValue(1010)
    expect(endReading()).toHaveAccessibleDescription('= 10.00 L × ₹100.00 = ₹1,000.00')
    expect(screen.queryByLabelText('UPI (₹)')).not.toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Review close' }))
    await user.click(screen.getByRole('button', { name: 'Confirm close' }))

    expect(shiftApi.closeShift).toHaveBeenCalledWith(3, 11, expect.objectContaining({
      fuelReadings: [expect.objectContaining({ nozzleId: 21, endReading: 1010 })],
      cashCollected: 900, upiCollected: 100, cardCollected: 0, fleetCardCollected: 0,
    }), expect.any(String))
  })

  it('saves no blind count until the readings and a count are entered, and none when the confirm is cancelled', async () => {
    const user = setupUser()
    const blindShift = { ...shift, blindCountRequired: true, blindCount: null }
    vi.mocked(shiftApi.getShift).mockResolvedValue(blindShift)
    renderWithProviders(<CloseShiftModal shift={blindShift} onClose={vi.fn()} />)
    const saveCount = () => screen.getByRole('button', { name: 'Save count & continue' })

    await user.type(cashTotalField('Cash in bag (₹)'), '900')
    expect(saveCount()).toBeDisabled()
    await user.type(endReading(), '1010')
    expect(saveCount()).toBeEnabled()

    await user.click(saveCount())
    await user.click(within(screen.getByRole('dialog', { name: 'Save the count?' })).getByRole('button', { name: 'Cancel' }))

    expect(screen.queryByRole('dialog', { name: 'Save the count?' })).not.toBeInTheDocument()
    expect(shiftApi.recordBlindCount).not.toHaveBeenCalled()
    expect(cashTotalField('Cash in bag (₹)')).toHaveValue(900)
    expect(saveCount()).toBeEnabled()
  })

  it('shows a refused blind count in the form and keeps asking for it', async () => {
    const user = setupUser()
    const blindShift = { ...shift, blindCountRequired: true, blindCount: null }
    vi.mocked(shiftApi.getShift).mockResolvedValue(blindShift)
    vi.mocked(shiftApi.recordBlindCount).mockRejectedValue(new Error('down'))
    renderWithProviders(<CloseShiftModal shift={blindShift} onClose={vi.fn()} />)

    await user.type(endReading(), '1010')
    await user.type(cashTotalField('Cash in bag (₹)'), '900')
    await user.click(screen.getByRole('button', { name: 'Save count & continue' }))
    await user.click(within(screen.getByRole('dialog', { name: 'Save the count?' })).getByRole('button', { name: 'Save the count' }))

    expect(await screen.findByText('Could not save the count. Please try again.')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Save count & continue' })).toBeEnabled()
    expect(endReading()).toHaveValue(1010)
  })

  it('keeps the test litres behind a link and opens them when a restored draft has some', async () => {
    const user = setupUser()
    const { unmount } = renderWithProviders(<CloseShiftModal shift={shift} onClose={vi.fn()} />)
    expect(screen.queryByLabelText('Nozzle #1 · Petrol – test litres')).not.toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: '+ Test litres returned (optional)' }))
    expect(screen.getByLabelText('Nozzle #1 · Petrol – test litres')).toBeInTheDocument()
    unmount()

    localStorage.setItem('ppms_draft:close-shift:11', JSON.stringify({
      savedAt: Date.now() - 60_000,
      values: {
        endReadings: { 21: '1010' }, noChangeNozzleIds: [], testLitres: { 21: '5' }, testLitresNote: '',
        cash: '', upi: '', card: '', fleetCard: '', discrepancyReason: '',
        handoverDetails: { incomingOperatorId: null, physicalCashVerified: false, meterReadingsVerified: false, notes: '' },
        creditRows: [], submitAttempt: null,
      },
    }))
    renderWithProviders(<CloseShiftModal shift={shift} onClose={vi.fn()} />)

    expect(screen.getByLabelText('Nozzle #1 · Petrol – test litres')).toHaveValue(5)
    expect(screen.getByText('Sold 5.00 L')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: '+ Test litres returned (optional)' })).not.toBeInTheDocument()
  })
})
