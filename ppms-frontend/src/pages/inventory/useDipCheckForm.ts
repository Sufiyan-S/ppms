import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { inventoryApi } from '../../api/inventoryApi'
import type { OpenShiftNozzle, RecordDipCheckRequest, TankStock } from '../../api/inventoryApi'
import { userApi } from '../../api/userApi'
import type { StaffMember } from '../../api/userApi'
import { dipCheckFigures, soldLessTestLitres, soldSinceOpening, testLitresOf, varianceKind } from './dipCheckFigures'

/** What the dip check fields hold, and what is still needed before the check can be sent. */
export interface DipCheckForm {
  tank: TankStock
  measured: string
  setMeasured: (value: string) => void
  meterReadings: Record<number, string>
  setMeterReadings: React.Dispatch<React.SetStateAction<Record<number, string>>>
  testLitres: Record<number, string>
  setTestLitres: React.Dispatch<React.SetStateAction<Record<number, string>>>
  varianceConfirmed: boolean
  setVarianceConfirmed: (value: boolean) => void
  checkedByUserId: string
  setCheckedByUserId: (value: string) => void
  notes: string
  setNotes: (value: string) => void
  staff: StaffMember[]
  openShiftNozzles: OpenShiftNozzle[]
  openShiftNozzlesLoading: boolean
  missingReadingCount: number
  stillNeeded: string[]
  request: () => RecordDipCheckRequest
}

/** A dip check of one tank, with the current meter reading of every nozzle on an open shift drawing from it. */
export function useDipCheckForm(pumpId: number, tank: TankStock): DipCheckForm {
  const { t } = useTranslation(['inventory', 'common'])
  const [measured,          setMeasuredValue]     = useState('')
  const [meterReadings,     setMeterReadings]     = useState<Record<number, string>>({})
  const [testLitres,        setTestLitres]        = useState<Record<number, string>>({})
  const [varianceConfirmed, setVarianceConfirmed] = useState(false)
  const [checkedByUserId,   setCheckedByUserId]   = useState<string>('')
  const [notes,             setNotes]             = useState('')

  const { data: staff = [] } = useQuery({
    queryKey: ['staff', pumpId],
    queryFn:  () => userApi.getStaff(pumpId),
  })

  const { data: openShiftNozzles = [], isLoading: openShiftNozzlesLoading } = useQuery({
    queryKey: ['openShiftNozzles', pumpId, tank.tankId],
    queryFn:  () => inventoryApi.getOpenShiftNozzles(pumpId, tank.tankId),
  })

  const { variance } = dipCheckFigures(tank.currentStock, openShiftNozzles, meterReadings, measured, testLitres)
  const varianceBeyondTolerance = variance !== null && varianceKind(variance, tank.dipTolerance) !== 'within'
  const testLitresInvalid = openShiftNozzles.some(n => (meterReadings[n.nozzleId] ?? '') !== ''
    && soldSinceOpening(n, meterReadings[n.nozzleId]) !== null
    && soldLessTestLitres(n, meterReadings[n.nozzleId], testLitres) === null)
  const missingReadingCount = openShiftNozzles.filter(n => (meterReadings[n.nozzleId] ?? '') === '').length
  const stillNeeded = openShiftNozzlesLoading ? [] : [
    ...(measured === '' ? [t('dipCheck.stillNeeded.dipReading')] : []),
    ...(missingReadingCount > 0 ? [t('dipCheck.stillNeeded.meterReadings', { count: missingReadingCount })] : []),
    ...(testLitresInvalid ? [t('dipCheck.stillNeeded.testLitres')] : []),
    ...(varianceBeyondTolerance && !varianceConfirmed ? [t('dipCheck.stillNeeded.confirmVariance')] : []),
  ]

  return {
    tank,
    measured,
    setMeasured: value => { setMeasuredValue(value); setVarianceConfirmed(false) },
    meterReadings, setMeterReadings, testLitres, setTestLitres, varianceConfirmed, setVarianceConfirmed,
    checkedByUserId, setCheckedByUserId, notes, setNotes, staff, openShiftNozzles, openShiftNozzlesLoading,
    missingReadingCount, stillNeeded,
    request: () => ({
      tankId:           tank.tankId,
      measuredQuantity: Number(measured),
      checkedByUserId:  checkedByUserId ? Number(checkedByUserId) : undefined,
      notes:            notes.trim() || undefined,
      nozzleReadings:   openShiftNozzles.map(n => ({
        nozzleId: n.nozzleId,
        meterReading: Number(meterReadings[n.nozzleId]),
        ...(testLitresOf(testLitres, n.nozzleId) > 0 && { testLitres: testLitresOf(testLitres, n.nozzleId) }),
      })),
    }),
  }
}
