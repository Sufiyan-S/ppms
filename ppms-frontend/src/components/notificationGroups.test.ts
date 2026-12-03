import { afterEach, describe, expect, it } from 'vitest'
import type { Notification } from '../api/notificationApi'
import { groupIdenticalNotifications, notificationText } from './notificationGroups'
import { changeAppLanguage } from '../i18n'

function reminder(id: number, createdAt: string, title = 'UPI Settlement Reminder'): Notification {
  return {
    id, pumpId: 3, type: 'SETTLEMENT_REMINDER', title, message: "Record today's UPI settlement", createdAt,
    read: false, target: { route: '/dashboard/settlements', params: {} },
  }
}

describe('groupIdenticalNotifications', () => {
  it('shows identical alerts once with their count, keeping the newest and every id', () => {
    const groups = groupIdenticalNotifications([
      reminder(1, '2026-11-22T12:30:00Z'),
      reminder(2, '2026-11-23T12:30:00Z'),
      reminder(3, '2026-11-23T12:30:00Z', 'Card Settlement Reminder'),
    ])

    expect(groups).toHaveLength(2)
    expect(groups[0]).toEqual({ latest: expect.objectContaining({ id: 2 }), count: 2, ids: [1, 2] })
    expect(groups[1]).toEqual({ latest: expect.objectContaining({ id: 3 }), count: 1, ids: [3] })
  })
})

describe('notificationText', () => {
  const lowStock = (code: string | null): Notification => ({
    ...reminder(7, '2026-11-23T12:30:00Z'),
    type: 'LOW_STOCK',
    title: 'Low Tank Stock',
    message: 'T1 (DIESEL) is at 12.5% — delivery needed.',
    code,
    params: code ? { tankName: 'T1', fuelTypeCode: 'DIESEL', stockPercent: '12.5' } : null,
  })

  afterEach(async () => {
    await changeAppLanguage('en')
  })

  it('shows the stored English title and message to English users', () => {
    expect(notificationText(lowStock('LOW_STOCK'))).toEqual({
      title: 'Low Tank Stock', message: 'T1 (DIESEL) is at 12.5% — delivery needed.',
    })
  })

  it('builds the title and message in the user\'s language from the code and params', async () => {
    await changeAppLanguage('hi')
    expect(notificationText(lowStock('LOW_STOCK'))).toEqual({
      title: 'टैंक में स्टॉक कम', message: 'T1 (डीज़ल) में 12.5% स्टॉक बचा है — डिलीवरी मँगवाएँ।',
    })
  })

  it('names a shift cash alert as short or excess in the user\'s language', async () => {
    await changeAppLanguage('hi')
    const shiftShort: Notification = {
      ...reminder(8, '2026-11-23T12:30:00Z'),
      type: 'SHIFT_CASH_DISCREPANCY',
      title: 'Shift Cash Short',
      message: "Shift 'Morning' (#30) of Ravi on 2026-11-23 closed short by ₹50.00.",
      code: 'SHIFT_CASH_DISCREPANCY',
      params: { operatorName: 'Ravi', shiftName: 'Morning', shiftDate: '2026-11-23', discrepancyTypeCode: 'SHORT', amount: '50.00', shiftId: 30 },
    }

    expect(notificationText(shiftShort)).toEqual({
      title: 'शिफ्ट नकद कम',
      message: 'Ravi की शिफ्ट Morning (2026-11-23) ₹50.00 कम के साथ बंद हुई।',
    })
  })

  it('tells an owner in Marathi which meter change waits and the litres dispensed after the last close', async () => {
    await changeAppLanguage('mr')
    const meterChange: Notification = {
      ...reminder(9, '2026-11-23T12:30:00Z'),
      type: 'METER_ADJUSTMENT_REQUESTED',
      title: 'Meter Change to Approve',
      message: 'Asha asked to reset the meter of nozzle #2 (PETROL): 12.500 L dispensed after the last shift closed.',
      code: 'METER_ADJUSTMENT_REQUESTED',
      params: {
        requestedByName: 'Asha', nozzleNumber: 2, fuelTypeCode: 'PETROL', adjustmentTypeCode: 'RESET',
        oldMeterFinalReading: '1012.500', newReading: '0.000', dispensedAfterLastClose: '12.500', adjustmentId: 60,
      },
    }

    expect(notificationText(meterChange)).toEqual({
      title: 'मंजुरीसाठी मीटर बदल',
      message: 'Asha यांनी नोझल #2 (पेट्रोल) च्या मीटर बदलाची मंजुरी मागितली: मीटर 0 वर रीसेट, मागील शिफ्ट बंद झाल्यानंतर 12.500 L निघाले.',
    })
  })

  it('shows a dip check variance in English with the tank and the litres beyond tolerance', () => {
    const variance: Notification = {
      ...reminder(10, '2026-11-23T12:30:00Z'),
      type: 'DIP_CHECK_VARIANCE',
      title: 'Dip Check Variance',
      message: "Dip check of tank 'T-1' found -30.500 L against the 1000.000 L expected, beyond the 20 L tolerance.",
      code: 'DIP_CHECK_VARIANCE',
      params: { tankIdentifier: 'T-1', variance: '-30.500', measured: '969.500', expected: '1000.000', tolerance: '20', dipCheckId: 5 },
    }

    expect(notificationText(variance)).toEqual({
      title: 'Dip Check Variance',
      message: "Dip check of tank 'T-1' found -30.500 L against the 1000.000 L expected, beyond the 20 L tolerance.",
    })
  })

  it('falls back to the stored English for notifications saved without a code', async () => {
    await changeAppLanguage('mr')
    expect(notificationText(lowStock(null)).title).toBe('Low Tank Stock')
  })
})
