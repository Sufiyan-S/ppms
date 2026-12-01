import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { History } from 'lucide-react'
import { ancillaryApi } from '../../api/ancillaryApi'
import type { AncillaryStockDelivery, AncillaryProduct } from '../../api/ancillaryApi'
import { Pagination } from '../../components/Pagination'
import { EmptyState } from '../../components/EmptyState'
import { LoadError } from '../../components/LoadError'
import { SkeletonRows } from '../../components/Skeleton'
import { StockInDialog } from './StockInDialog'
import { fmtDate } from './ancillaryFormat'
import { DataTable } from '../../components/DataTable'
import type { DataTableColumn } from '../../components/DataTable'
import { StatusBadge } from '../../components/StatusBadge'
import { MoneyText } from '../../components/AmountText'
import { PageSection } from '../../components/layout/PageSection'
import { useIsPhone } from '../../hooks/useIsPhone'

function totalCost(delivery: AncillaryStockDelivery): number | null {
  return delivery.costPricePerUnit == null ? null : delivery.costPricePerUnit * delivery.quantityUnits
}

export function StockInTab({
  pumpId, products, canRecordStockIn, canViewCost, isRecording, onRecordClosed, onRefresh,
}: {
  pumpId: number
  products: AncillaryProduct[]
  canRecordStockIn: boolean
  canViewCost: boolean
  isRecording: boolean
  onRecordClosed: () => void
  onRefresh: () => void
}) {
  const { t } = useTranslation('ancillary')
  const qc = useQueryClient()
  const [deliveryPage, setDeliveryPage] = useState(0)
  const [deliveryPageSize, setDeliveryPageSize] = useState(10)
  const productMap = new Map(products.map((product) => [product.id, product]))

  const { data: deliveriesPage, isLoading, isLoadingError, refetch } = useQuery({
    queryKey: ['ancillaryDeliveries', pumpId, deliveryPage, deliveryPageSize],
    queryFn:  () => ancillaryApi.getDeliveries(pumpId, deliveryPage, deliveryPageSize),
  })
  const deliveries = deliveriesPage?.content ?? []
  const isPhone = useIsPhone()
  const productName = (d: AncillaryStockDelivery) => productMap.get(d.productId)?.displayName ?? t('stockInTab.productFallback', { id: d.productId })

  const phoneColumns: DataTableColumn<AncillaryStockDelivery>[] = [
    {
      key: 'product', header: t('fields.product'), cell: (d) => (
        <span className="flex items-start justify-between gap-3">
          <span className="min-w-0">
            <span className="block font-medium text-ink">{productName(d)}</span>
            <span className="block text-xs text-ink-3">
              {fmtDate(d.deliveryDate)} · {d.quantityUnits}{canViewCost && <> × <MoneyText value={d.costPricePerUnit} /></>}
              {d.invoiceReference && ` · ${d.invoiceReference}`}
            </span>
          </span>
          {canViewCost && <MoneyText value={totalCost(d)} className="font-semibold text-ink" />}
        </span>
      ),
    },
    { key: 'type', header: t('fields.type'), cell: (d) => d.isBackfilled && <StatusBadge tone="info" icon={History} label={t('fields.backfilled')} /> },
  ]

  const columns: DataTableColumn<AncillaryStockDelivery>[] = isPhone ? phoneColumns : [
    { key: 'date', header: t('fields.date'), className: 'px-5 text-ink-2', cell: (d) => fmtDate(d.deliveryDate) },
    { key: 'product', header: t('fields.product'), className: 'px-5', cell: (d) => (
      <div className="flex flex-col">
        <span className="font-medium text-ink">{productName(d)}</span>
        <span className="text-xs text-ink-3">#{d.productId}</span>
      </div>
    ) },
    { key: 'qty', header: t('fields.qty'), numeric: true, className: 'px-5 font-medium', cell: (d) => d.quantityUnits },
    ...(canViewCost ? [
      { key: 'costPerUnit', header: t('stockInTab.costPerUnit'), numeric: true, className: 'px-5', cell: (d: AncillaryStockDelivery) => <MoneyText value={d.costPricePerUnit} /> },
      { key: 'totalCost', header: t('stockInTab.totalCost'), numeric: true, className: 'px-5 font-medium', cell: (d: AncillaryStockDelivery) => <MoneyText value={totalCost(d)} /> },
    ] : []),
    { key: 'invoice', header: t('stockInTab.invoice'), className: 'px-5 text-ink-3', cell: (d) => d.invoiceReference ?? '—' },
    { key: 'type', header: t('fields.type'), className: 'px-5', cell: (d) => d.isBackfilled && <StatusBadge tone="info" icon={History} label={t('fields.backfilled')} /> },
  ]

  return (
    <div className="flex flex-col gap-(--density-gap)">
      {!canRecordStockIn && (
        <div className="ui-alert ui-alert-warning text-sm">
          {t('stockInTab.onlyOwnerOrAdmin')}
        </div>
      )}

      {isRecording && (
        <StockInDialog
          pumpId={pumpId}
          products={products}
          onClose={onRecordClosed}
          onSuccess={() => {
            onRecordClosed()
            setDeliveryPage(0)
            qc.invalidateQueries({ queryKey: ['ancillaryDeliveries', pumpId] })
            onRefresh()
          }}
        />
      )}

      <PageSection title={t('stockInTab.recent')} flush>
        {isLoading ? (
          <div className="px-5 py-4" aria-busy="true"><SkeletonRows count={5} /></div>
        ) : isLoadingError ? (
          <LoadError onRetry={() => void refetch()} className="m-4" />
        ) : deliveries.length === 0 ? (
          <EmptyState icon="generic" title={t('stockInTab.emptyTitle')} subtitle={t('stockInTab.emptySubtitle')} />
        ) : (
          <>
          <DataTable
            caption={t('stockInTab.caption')}
            captionHidden
            columns={columns}
            rows={deliveries}
            rowKey={(d) => d.id}
            cardsOnPhone
            className="rounded-none border-0"
          />
          {deliveriesPage && (
            <div className="px-5">
              <Pagination
                data={deliveriesPage}
                onPageChange={p => setDeliveryPage(p)}
                onPageSizeChange={s => { setDeliveryPageSize(s); setDeliveryPage(0) }}
                pageSizeOptions={[10, 20, 50]}
              />
            </div>
          )}
          </>
        )}
      </PageSection>
    </div>
  )
}
