import { useEffect } from 'react'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { useLocation, useSearchParams } from 'react-router-dom'
import { Check, Gauge, Info } from 'lucide-react'
import { useTranslation } from 'react-i18next'
import { pumpApi } from '../../api/pumpApi'
import type { PumpSummary, SetupChecklist } from '../../api/pumpApi'
import { useAuthStore } from '../../store/authStore'
import { usePumpStore } from '../../store/usePumpStore'
import { canPerformAction } from '../../permissions/permissions'
import type { FuelType } from '../../types/shift'
import { isPriceStale } from '../../utils/fuelPrices'
import { Page } from '../../components/layout/Page'
import { PageHeader } from '../../components/layout/PageHeader'
import { PageSection } from '../../components/layout/PageSection'
import { useUrlParam } from '../../components/layout/useUrlParam'
import { SkeletonRows } from '../../components/Skeleton'
import { StatusBadge } from '../../components/StatusBadge'
import { DemoBadge } from '../../components/DemoBadge'
import { FuelPriceCard } from './prices/FuelPriceCard'
import { StalePricesAlert } from './prices/StalePricesAlert'
import { ManagerMeterAdjustments } from './nozzles/ManagerMeterAdjustments'
import { SetupArea } from './SetupArea'
import { SetupHub } from './SetupHub'
import { SetupStepper } from './SetupStepper'
import type { SectionKey } from './sectionKey'
import { firstStepToDo, isSectionKey, isSetupComplete, searchForHub } from './setupStepOrder'
import { useSetupOverview } from './useSetupOverview'

/** ?action= values the command palette can open Setup with. */
const ACTION_STEPS: Record<string, SectionKey> = { 'add-staff': 'staff', 'set-fuel-prices': 'prices' }

/** A manager sees today's fuel prices, which only the owner or an admin may change, and asks for meter adjustments. */
function ManagerFuelPrices({ pump }: { pump: PumpSummary }) {
  const { t } = useTranslation('setup')
  const { data: currentPrices = [] } = useQuery({
    queryKey: ['fuelPrices', pump.id],
    queryFn: () => pumpApi.getCurrentPrices(pump.id),
  })
  const fuelTypes = [...new Set(pump.dus.flatMap((du) => du.nozzles.map((nozzle) => nozzle.fuelType)))] as FuelType[]
  return (
    <>
      <div className="ui-alert flex items-start gap-2.5 border border-info bg-info-bg text-sm text-info">
        <Info size={16} strokeWidth={2} aria-hidden="true" className="mt-0.5 shrink-0" />
        <p>{t('sections.managerNote')}</p>
      </div>
      <PageSection title={t('steps.names.prices')}>
        <div className="space-y-4">
          {currentPrices.length > 0 && isPriceStale(currentPrices) && <StalePricesAlert currentPrices={currentPrices} />}
          <div className="grid gap-3 sm:grid-cols-2 xl:grid-cols-3">
            {fuelTypes.map((fuelType) => (
              <FuelPriceCard key={fuelType} fuelType={fuelType}
                currentPrice={currentPrices.find((price) => price.fuelType === fuelType)?.pricePerUnit} />
            ))}
          </div>
        </div>
      </PageSection>
      <PageSection title={t('nozzles.reading.managerTitle')}>
        <ManagerMeterAdjustments pumpId={pump.id} />
      </PageSection>
    </>
  )
}

interface OwnerSetupProps {
  pump: PumpSummary
  checklist: SetupChecklist | undefined
  requestedStep: SectionKey | null
  isAddStaffOpen: boolean
  onOpenAddStaff: () => void
  onCloseAddStaff: () => void
}

/** The stepper while required steps are still to do; afterwards the settings hub, or the one area it opened. */
function OwnerSetup({ pump, checklist, requestedStep, ...staffProps }: OwnerSetupProps) {
  const queryClient = useQueryClient()
  const { currentPrices, staffCount, summaries } = useSetupOverview(pump, checklist)
  const areaProps = { pump, currentPrices, staffCount, onPumpUpdated: () => queryClient.invalidateQueries({ queryKey: ['myPumps'] }), ...staffProps }

  if (!isSetupComplete(checklist)) {
    const currentStep = requestedStep ?? firstStepToDo(checklist)
    return <SetupStepper {...areaProps} currentStep={currentStep} checklist={checklist} summary={summaries[currentStep].text} />
  }
  return requestedStep
    ? <SetupArea {...areaProps} section={requestedStep} summary={summaries[requestedStep].text} />
    : <SetupHub checklist={checklist} summaries={summaries} />
}

export default function SetupPage() {
  const { t } = useTranslation(['setup', 'common'])
  const role = useAuthStore((state) => state.user?.role)
  const selectedPumpId = usePumpStore((state) => state.selectedPumpId)
  const { pathname } = useLocation()
  const [searchParams, setSearchParams] = useSearchParams()
  const action = useUrlParam('action')
  const canManageSetup = canPerformAction('setup:manage', role)

  const { data: pumps = [], isLoading } = useQuery({
    queryKey: ['myPumps'],
    queryFn: pumpApi.getMyPumps,
  })
  const pump = pumps.find((p) => p.id === selectedPumpId) ?? null

  const { data: checklist, isPending: checklistPending } = useQuery({
    queryKey: ['setup-checklist', pump?.id],
    queryFn: () => pumpApi.getSetupChecklist(pump!.id),
    enabled: !!pump && canManageSetup,
  })

  const sectionParam = searchParams.get('section')
  const actionStep = action.value ? ACTION_STEPS[action.value] : undefined
  const requestedStep = actionStep ?? (isSectionKey(sectionParam) ? sectionParam : null)
  const complete = isSetupComplete(checklist)

  // Puts the starting step in the address once, so finishing it does not move the owner on mid-task.
  useEffect(() => {
    if (!canManageSetup || !pump || requestedStep || checklistPending || complete) return
    setSearchParams((params) => {
      const updated = new URLSearchParams(params)
      updated.set('section', firstStepToDo(checklist))
      return updated
    }, { replace: true })
  }, [canManageSetup, pump, requestedStep, checklistPending, complete, checklist, setSearchParams])

  const closeAddStaff = () => setSearchParams((params) => {
    const updated = new URLSearchParams(params)
    updated.delete('action')
    updated.set('section', 'staff')
    return updated
  }, { replace: true })

  const isAreaOfHub = canManageSetup && complete && !!requestedStep

  return (
    <Page>
      <PageHeader
        title={t('page.title')}
        description={pump ? `${pump.name} · ${pump.address}` : t('page.subtitle')}
        backLink={isAreaOfHub ? { to: `${pathname}${searchForHub(searchParams)}`, label: t('hub.backLink') } : undefined}
        badges={pump && (
          <>
            {pump.demo && <DemoBadge />}
            {checklist && (complete
              ? <StatusBadge tone="ok" icon={Check} label={t('steps.complete')} />
              : <StatusBadge tone="warn" label={t('checklist.doneCount', { done: checklist.doneCount, required: checklist.requiredCount })} />
            )}
            {canManageSetup && (
              <StatusBadge tone="neutral" icon={Gauge} label={t('sections.duUsage', { used: pump.dus.length, max: pump.maxDuCount })} />
            )}
          </>
        )}
      />

      {pump?.demo && <p className="ui-alert text-sm border border-info bg-info-bg text-info">{t('demo.banner')}</p>}

      {!isLoading && pumps.length === 0 ? (
        <p className="ui-empty">{t('page.noPumps')}</p>
      ) : !pump ? (
        !isLoading && <p className="ui-empty">{t('common:notices.noPump')}</p>
      ) : !canManageSetup ? (
        <ManagerFuelPrices pump={pump} />
      ) : checklistPending ? (
        <div className="ui-card"><SkeletonRows count={4} /></div>
      ) : (
        <OwnerSetup
          pump={pump}
          checklist={checklist}
          requestedStep={requestedStep}
          isAddStaffOpen={action.value === 'add-staff'}
          onOpenAddStaff={() => action.set('add-staff')}
          onCloseAddStaff={closeAddStaff}
        />
      )}
    </Page>
  )
}
