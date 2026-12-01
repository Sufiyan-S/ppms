import i18n, { initI18n, loadNamespaces } from '../i18n'
import { NAMESPACES } from '../i18n/languages'
import { enResources } from '../locales/en'

/** Tests render components without their page loader, so every English namespace is added before the first test. */
export async function initI18nWithAllEnglish(): Promise<void> {
  await initI18n('en')
  for (const [namespace, resources] of Object.entries(enResources)) {
    i18n.addResourceBundle('en', namespace, resources)
  }
  await loadNamespaces(NAMESPACES)
}
