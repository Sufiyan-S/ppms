import { useState } from 'react'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { shiftApi } from '../../../api/shiftApi'
import type { Shift } from '../../../types/shift'
import { toDenominations } from '../../../components/cash/denominations'
import type { DenominationCounts } from '../../../components/cash/denominations'
import { parseApiError } from '../../../utils/apiError'
import { emptyNum } from '../components/creditRow'

/** The figures typed for a blind count and the call that saves them. Once saved the count is locked. */
export function useBlindCount(shift: Shift, onCounted: (shift: Shift) => void) {
  const { t } = useTranslation('shifts')
  const queryClient = useQueryClient()
  const [cash, setCash] = useState('')
  const [cashCounts, setCashCounts] = useState<DenominationCounts | null>(null)
  const [upi, setUpi] = useState('')
  const [card, setCard] = useState('')
  const [fleetCard, setFleetCard] = useState('')
  const [error, setError] = useState<string | null>(null)

  const mutation = useMutation({
    mutationFn: () => shiftApi.recordBlindCount(shift.pumpId, shift.id, {
      cashCollected: emptyNum(cash),
      ...(cashCounts && { cashDenominations: toDenominations(cashCounts) }),
      upiCollected: emptyNum(upi),
      cardCollected: emptyNum(card),
      fleetCardCollected: emptyNum(fleetCard),
    }),
    onSuccess: (counted) => {
      queryClient.setQueryData(['shift', shift.pumpId, shift.id], counted)
      queryClient.invalidateQueries({ queryKey: ['activeShifts', shift.pumpId] })
      onCounted(counted)
    },
    onError: (err: unknown) => setError(parseApiError(err, t('blindCount.saveFailed'))),
  })

  const save = () => {
    setError(null)
    mutation.mutate()
  }

  return {
    cash, setCash, cashCounts, setCashCounts, upi, setUpi, card, setCard, fleetCard, setFleetCard,
    anyEntered: [cash, upi, card, fleetCard].some((value) => value !== ''),
    error,
    isSaving: mutation.isPending,
    save,
  }
}

export type BlindCountEntry = ReturnType<typeof useBlindCount>
