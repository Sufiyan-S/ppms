import { describe, expect, it } from 'vitest'
import { loadLocaleFile } from './index'
import shifts from '../locales/en/shifts.json'

describe('loadLocaleFile', () => {
  it('loads an English namespace on demand', async () => {
    await expect(loadLocaleFile('en', 'shifts')).resolves.toEqual(shifts)
  })

  it('loads a Hindi namespace on demand', async () => {
    const hindi = await loadLocaleFile('hi', 'shifts')
    expect(Object.keys(hindi).sort()).toEqual(Object.keys(shifts).sort())
  })

  it('refuses a namespace that has no file', async () => {
    await expect(loadLocaleFile('en', 'unknown')).rejects.toThrow('No unknown translations for en')
  })
})
