import { vi } from 'vitest'

// Test files share one worker; a fresh module registry keeps mocks and module state from leaking between files.
vi.resetModules()

const { initI18nWithAllEnglish } = await import('./initI18nWithAllEnglish')
await initI18nWithAllEnglish()
