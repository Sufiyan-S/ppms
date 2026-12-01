import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { shiftApi } from '../../../api/shiftApi'
import { renderWithProviders } from '../../../test/renderWithProviders'
import { shift } from '../closeShiftModalTestData'
import { BlindCountForm } from './BlindCountForm'

vi.mock('../../../api/shiftApi', () => ({ shiftApi: { recordBlindCount: vi.fn() } }))

describe('BlindCountForm', () => {
  beforeEach(() => {
    vi.mocked(shiftApi.recordBlindCount).mockResolvedValue(shift)
  })

  it('asks for the cash total by default and saves it without a note breakdown', async () => {
    const user = userEvent.setup()
    const onCounted = vi.fn()
    renderWithProviders(<BlindCountForm shift={shift} onCounted={onCounted} />)

    expect(screen.queryByLabelText('Number of ₹500 notes')).not.toBeInTheDocument()
    await user.type(screen.getByLabelText('Cash in bag (₹)'), '900')
    await user.click(screen.getByRole('button', { name: 'Save the count' }))

    expect(shiftApi.recordBlindCount).toHaveBeenCalledWith(3, 11,
      { cashCollected: 900, upiCollected: 0, cardCollected: 0, fleetCardCollected: 0 })
    expect(onCounted).toHaveBeenCalledWith(shift)
  })

  it('counts by notes when asked and sends the breakdown with the counted total', async () => {
    const user = userEvent.setup()
    renderWithProviders(<BlindCountForm shift={shift} onCounted={vi.fn()} />)

    await user.click(screen.getByRole('button', { name: 'Count by notes' }))
    await user.type(screen.getByLabelText('Number of ₹500 notes'), '2')
    await user.click(screen.getByRole('button', { name: 'Save the count' }))

    expect(shiftApi.recordBlindCount).toHaveBeenCalledWith(3, 11, expect.objectContaining({
      cashCollected: 1000,
      cashDenominations: { notes500: 2, notes200: 0, notes100: 0, notes50: 0, notes20: 0, notes10: 0, coins: 0 },
    }))
  })
})
