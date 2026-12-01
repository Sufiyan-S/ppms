import i18n from 'i18next'
import type { TOptions } from 'i18next'
import { initReactI18next } from 'react-i18next'
import resourcesToBackend from 'i18next-resources-to-backend'
import common from '../locales/en/common.json'
import nav from '../locales/en/nav.json'
import { loadDevanagariFont } from './fonts'
import { DEFAULT_LANGUAGE, SUPPORTED_LANGUAGES, isAppLanguage, usesDevanagari } from './languages'
import type { AppLanguage, AppNamespace } from './languages'

/** Bundled English for the app shell (loading screen, page titles, menu); every other namespace waits for its page. */
export const FIRST_SCREEN_NAMESPACES: AppNamespace[] = ['common', 'nav']

// Each language and namespace is its own lazily loaded chunk, apart from the bundled first-screen English.
const lazyLocaleFiles = import.meta.glob<{ default: Record<string, unknown> }>([
  '../locales/*/*.json',
  '!../locales/en/common.json',
  '!../locales/en/nav.json',
])

export function loadLocaleFile(language: string, namespace: string) {
  const load = lazyLocaleFiles[`../locales/${language}/${namespace}.json`]
  if (!load) return Promise.reject(new Error(`No ${namespace} translations for ${language}`))
  return load().then((module) => module.default)
}

function applyLanguageToPage(language: string) {
  if (!isAppLanguage(language) || typeof document === 'undefined') return
  document.documentElement.lang = language
  if (usesDevanagari(language)) void loadDevanagariFont()
}

/** Loads the app shell's translations in the language before the first render, so the first screen is not English-then-Hindi. */
export async function initI18n(language: AppLanguage): Promise<void> {
  if (!i18n.isInitialized) {
    i18n.on('languageChanged', applyLanguageToPage)
    await i18n
      .use(resourcesToBackend(loadLocaleFile))
      .use(initReactI18next)
      .init({
        lng: language,
        fallbackLng: DEFAULT_LANGUAGE,
        supportedLngs: SUPPORTED_LANGUAGES,
        ns: [...FIRST_SCREEN_NAMESPACES],
        defaultNS: 'common',
        resources: { en: { common, nav } },
        partialBundledLanguages: true,
        interpolation: { escapeValue: false },
        react: { useSuspense: false },
      })
  } else {
    await i18n.changeLanguage(language)
  }
  applyLanguageToPage(language)
}

/** Resolves once the namespaces are loaded in the current language and its English fallback. */
export function loadNamespaces(namespaces: readonly AppNamespace[]): Promise<void> {
  return i18n.loadNamespaces([...namespaces])
}

/** Switches every screen to the language; resolves once its translations have loaded. */
export async function changeAppLanguage(language: AppLanguage): Promise<void> {
  await i18n.changeLanguage(language)
}

export function activeLanguage(): AppLanguage {
  const language = i18n.resolvedLanguage ?? i18n.language
  return isAppLanguage(language) ? language : DEFAULT_LANGUAGE
}

/** For keys built at run time, such as `enums:${code}` or `errors:${code}`, which the typed t() cannot check. */
export function translateKey(key: string, options?: TOptions): string {
  return (i18n.t as (key: string, options?: TOptions) => string)(key, options)
}

export function hasTranslation(key: string, options?: TOptions): boolean {
  return i18n.exists(key, options)
}

export default i18n
