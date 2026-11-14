/**
 * Import d'un PDF de règles : ce qu'il faut dire de la traduction une fois l'import terminé.
 *
 * Le livre est extrait dans sa langue, puis traduit vers l'autre langue de l'application. La
 * traduction peut aboutir, n'aboutir qu'en partie (des sections gardent leur texte d'origine)
 * ou ne pas aboutir du tout (seul l'onglet de la langue du livre est rempli).
 */

/** Titres de sections non traduites cités dans la note (le reste est résumé par « … »). */
export const MAX_UNTRANSLATED_SHOWN = 5;

export type ImportTranslation =
  /** Import dans une seule langue (langue du livre inconnue) : rien à dire. */
  | { kind: 'none' }
  /** Toutes les sections sont traduites vers `targets`. */
  | { kind: 'translated'; source: string; targets: string[] }
  /** `count` sections sur `total` gardent leur texte d'origine dans `targets`. */
  | { kind: 'partial'; source: string; targets: string[]; count: number; total: number; titles: string }
  /** Aucune traduction : seul l'onglet `source` est rempli ; `targets` restent vides. */
  | { kind: 'failed'; source: string; targets: string[] };

/**
 * @param byLanguage    sections reçues, par langue
 * @param sourceLanguage langue du livre
 * @param untranslated  titres des sections que la traduction n'a pas pu traiter
 * @param languages     langues de l'application, dans l'ordre des onglets
 */
export function importTranslation(
  byLanguage: Record<string, Record<string, string>> | undefined,
  sourceLanguage: string | null | undefined,
  untranslated: string[],
  languages: readonly string[]
): ImportTranslation {
  if (!byLanguage || !sourceLanguage || !languages.includes(sourceLanguage)) return { kind: 'none' };
  const others = languages.filter(l => l !== sourceLanguage);
  const translated = others.filter(l => Object.keys(byLanguage[l] ?? {}).length > 0);
  if (!translated.length) return { kind: 'failed', source: sourceLanguage, targets: others };
  if (!untranslated.length) return { kind: 'translated', source: sourceLanguage, targets: translated };
  const shown = untranslated.slice(0, MAX_UNTRANSLATED_SHOWN).join(', ');
  return {
    kind: 'partial',
    source: sourceLanguage,
    targets: translated,
    count: untranslated.length,
    total: Object.keys(byLanguage[sourceLanguage] ?? {}).length,
    titles: untranslated.length > MAX_UNTRANSLATED_SHOWN ? `${shown}…` : shown
  };
}
