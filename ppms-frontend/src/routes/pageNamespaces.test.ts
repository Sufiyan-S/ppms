import { describe, expect, it } from 'vitest'
import { NAMESPACES } from '../i18n/languages'
import { FIRST_SCREEN_NAMESPACES } from '../i18n'
import { pageLoaders } from './pageLoaders'

// Pages wait only for the namespaces their loader names; a namespace used but not named would show raw keys.
const sourceFiles = import.meta.glob<string>(['/src/**/*.{ts,tsx}', '!/src/**/*.test.{ts,tsx}', '!/src/test/**'], {
  eager: true,
  query: '?raw',
  import: 'default',
})
const PAGE_LOADERS_FILE = '/src/routes/pageLoaders.ts'
const englishFiles =import.meta.glob<Record<string, unknown>>('/src/locales/en/*.json', { eager: true, import: 'default' })

const namespacePattern = NAMESPACES.join('|')
const quotedKeyPattern = new RegExp(`['"](${namespacePattern}):([\\w.-]+)['"]`, 'g')
const templateKeyPattern = new RegExp(`\`(${namespacePattern}):`, 'g')
const useTranslationPattern = /useTranslation\(([^)]*)\)/g
const importPattern = /(?:^\s*(?:import|export)\s+(?!type\b)(?:[^'"]*?\sfrom\s+)?|\bimport\(\s*)['"](\.{1,2}\/[^'"]+)['"]/gm

// Only a key naming a text counts, so permission names such as 'credit:reassign' are not taken for translations.
function hasEnglishText(namespace: string, key: string): boolean {
  const parts = key.split('.')
  const last = parts.pop() ?? ''
  let node: unknown = englishFiles[`/src/locales/en/${namespace}.json`]
  for (const part of parts) {
    if (node === null || typeof node !== 'object') return false
    node = (node as Record<string, unknown>)[part]
  }
  if (node === null || typeof node !== 'object') return false
  return Object.entries(node).some(([name, text]) => typeof text === 'string' && (name === last || name.startsWith(`${last}_`)))
}

function resolveImport(fromFile: string, specifier: string): string | undefined {
  const folder = fromFile.split('/').slice(0, -1)
  for (const part of specifier.split('/')) {
    if (part === '..') folder.pop()
    else if (part !== '.') folder.push(part)
  }
  const base = folder.join('/')
  return [base, `${base}.ts`, `${base}.tsx`, `${base}/index.ts`, `${base}/index.tsx`].find((file) => file in sourceFiles)
}

function namespacesInFile(source: string): Set<string> {
  const used = new Set<string>()
  for (const [, namespace, key] of source.matchAll(quotedKeyPattern)) {
    if (hasEnglishText(namespace, key)) used.add(namespace)
  }
  for (const [, namespace] of source.matchAll(templateKeyPattern)) used.add(namespace)
  for (const [, args] of source.matchAll(useTranslationPattern)) {
    if (args.trim() === '') used.add('common')
    for (const [, namespace] of args.matchAll(/['"](\w+)['"]/g)) used.add(namespace)
  }
  return used
}

function namespacesUsedBy(entryFile: string): string[] {
  const used = new Set<string>()
  const visited = new Set<string>()
  const pending = [entryFile]
  while (pending.length > 0) {
    const file = pending.pop() as string
    if (visited.has(file)) continue
    visited.add(file)
    const source = sourceFiles[file]
    for (const namespace of namespacesInFile(source)) used.add(namespace)
    // Pages reached through pageLoaders.ts wait for their own namespaces.
    if (file === PAGE_LOADERS_FILE) continue
    for (const [, specifier] of source.matchAll(importPattern)) {
      const imported = resolveImport(file, specifier)
      if (imported) pending.push(imported)
    }
  }
  return [...used].sort()
}

const pageLoaderSource = sourceFiles[PAGE_LOADERS_FILE]
const declaredPages = [...pageLoaderSource.matchAll(/(\w+):\s*withTranslations\(\s*\(\) => import\('([^']+)'\),\s*\[([^\]]*)\]/g)]
  .map(([, page, path, namespaces]) => ({
    page,
    entryFile: resolveImport(PAGE_LOADERS_FILE, path) ?? path,
    namespaces: [...namespaces.matchAll(/'(\w+)'/g)].map(([, namespace]) => namespace),
  }))

describe('page loaders', () => {
  it('are all found in pageLoaders.ts', () => {
    expect(declaredPages.map(({ page }) => page).sort()).toEqual(Object.keys(pageLoaders).sort())
    expect(declaredPages.every(({ entryFile }) => entryFile in sourceFiles)).toBe(true)
  })

  it.each(declaredPages)('$page waits for every namespace its screen uses', ({ entryFile, namespaces }) => {
    const available = new Set<string>([...FIRST_SCREEN_NAMESPACES, ...namespaces])
    expect(namespacesUsedBy(entryFile).filter((namespace) => !available.has(namespace))).toEqual([])
  })

  // The shell reaches errors and enums only through a failed page request or a code label with an English default.
  it('leave the app shell with only the bundled namespaces', () => {
    const available = new Set<string>([...FIRST_SCREEN_NAMESPACES, 'enums', 'errors'])
    expect(namespacesUsedBy('/src/main.tsx').filter((namespace) => !available.has(namespace))).toEqual([])
  })

  it('finds namespaces used through imported files, hooks and prefixed keys', () => {
    expect(namespacesUsedBy('/src/pages/auth/LoginPage.tsx')).toEqual(expect.arrayContaining(['auth', 'errors']))
  })
})
