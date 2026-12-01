import { useState } from 'react'
import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'
import { renderWithProviders } from '../../../test/renderWithProviders'
import { anyAboveTestLimit, parseTestLitres } from '../../../utils/testLitres'
import { TestLitresFields } from './TestLitresFields'

function Harness({ startValues = {} }: { startValues?: Record<number, string> }) {
  const [values, setValues] = useState<Record<number, string>>(startValues)
  const [note, setNote] = useState('')
  const noteNeeded = anyAboveTestLimit(Object.values(values).map(parseTestLitres), 10)
  return (
    <TestLitresFields
      nozzles={[{ nozzleId: 1, label: 'Nozzle #1 · Petrol', meterLitres: 120, invalid: false }]}
      values={values}
      onChange={(nozzleId, value) => setValues((prev) => ({ ...prev, [nozzleId]: value }))}
      testVolume={5}
      maxTestLitres={10}
      noteNeeded={noteNeeded}
      note={note}
      onNoteChange={setNote}
    />
  )
}

const showLink = () => screen.getByRole('button', { name: '+ Test litres returned (optional)' })

describe('TestLitresFields', () => {
  it('stays behind a link until asked for, and hides again while nothing is entered', async () => {
    const user = userEvent.setup()
    renderWithProviders(<Harness />)

    expect(showLink()).toHaveAttribute('aria-expanded', 'false')
    expect(screen.queryByLabelText('Nozzle #1 · Petrol – test litres')).not.toBeInTheDocument()
    await user.click(showLink())
    expect(screen.getByLabelText('Nozzle #1 · Petrol – test litres')).toBeInTheDocument()
    expect(screen.queryByText(/Sold/)).not.toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: 'Hide' }))
    expect(screen.queryByLabelText('Nozzle #1 · Petrol – test litres')).not.toBeInTheDocument()
  })

  it('fills the pump test measure and shows the litres sold after the test', async () => {
    const user = userEvent.setup()
    renderWithProviders(<Harness />)

    await user.click(showLink())
    await user.click(screen.getByRole('button', { name: 'Fill 5.00 L on each nozzle' }))
    expect(screen.getByLabelText('Nozzle #1 · Petrol – test litres')).toHaveValue(5)
    expect(screen.getByText('Sold 115.00 L')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Hide' })).not.toBeInTheDocument()
    expect(screen.queryByLabelText(/Why more than/)).not.toBeInTheDocument()
  })

  it('opens by itself when a nozzle already has test litres', () => {
    renderWithProviders(<Harness startValues={{ 1: '5' }} />)

    expect(screen.getByLabelText('Nozzle #1 · Petrol – test litres')).toHaveValue(5)
    expect(screen.queryByRole('button', { name: '+ Test litres returned (optional)' })).not.toBeInTheDocument()
  })

  it('asks for a note once a nozzle returns more than the pump allows', async () => {
    const user = userEvent.setup()
    renderWithProviders(<Harness />)

    await user.click(showLink())
    await user.type(screen.getByLabelText('Nozzle #1 · Petrol – test litres'), '12')
    expect(screen.getByLabelText('Why more than 10.00 L of test fuel on a nozzle?')).toBeInTheDocument()
  })
})
