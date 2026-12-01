import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom'
import { authApi } from '../../api/authApi'
import ResetPasswordPage from './ResetPasswordPage'

vi.mock('../../api/authApi', () => ({
  authApi: { resetPassword: vi.fn().mockResolvedValue({ message: 'ok' }) },
}))

function CurrentAddress() {
  const location = useLocation()
  return <p data-testid="address">{location.pathname + location.search}</p>
}

describe('ResetPasswordPage', () => {
  it('takes the token out of the address bar and still uses it to reset the password', async () => {
    const user = userEvent.setup()
    render(
      <MemoryRouter initialEntries={['/reset-password?token=abc-123']}>
        <Routes>
          <Route path="/reset-password" element={<><ResetPasswordPage /><CurrentAddress /></>} />
          <Route path="/login" element={<p>Login screen</p>} />
        </Routes>
      </MemoryRouter>,
    )

    expect(await screen.findByTestId('address')).toHaveTextContent(/^\/reset-password$/)
    await user.type(screen.getByLabelText('New password'), 'Fresh@4567')
    await user.type(screen.getByLabelText('Confirm Password'), 'Fresh@4567')
    await user.click(screen.getByRole('button', { name: 'Reset password' }))

    expect(authApi.resetPassword).toHaveBeenCalledWith('abc-123', 'Fresh@4567')
    expect(await screen.findByText('Login screen')).toBeInTheDocument()
  })
})
