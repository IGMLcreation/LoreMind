import { Spell } from '../services/spell.model';

/**
 * Harmonisation des niveaux et des écoles d'un catalogue de sorts.
 *
 * Les sorts proposés par l'IA sont relevés morceau par morceau : d'un morceau à l'autre, le
 * même niveau sort écrit « 1 », « Niveau 1 » ou « NIVEAU 1, ZONE », le même palier « Tour de
 * magie », « Tour » ou « Cantrip », la même école « Sorts de foudre » ou « Foudre ». Ici, une
 * seule écriture par niveau et par école — sans rien demander à l'IA, donc toujours pareil :
 *
 * - un niveau numéroté s'écrit par son seul nombre (« Niveau 3, zone » → « 3 ») ; un palier
 *   propre au système garde son mot (« TIER 3, AOE » → « Tier 3 ») ;
 * - les sorts de niveau 0 portent tous le même nom (« Tour de magie » en français, « Cantrip »
 *   en anglais), suivi de leur précision s'ils en ont une (« Cantrip utilitaire » → « Tour de
 *   magie utilitaire ») ;
 * - une école perd son habillage (« Sorts de foudre » → « Foudre », « Fire spells » → « Fire ») ;
 * - deux écritures qui ne diffèrent que par la casse, les accents ou un pluriel n'en font
 *   qu'une : pour un niveau la plus fréquente, pour une école la plus courte (le singulier).
 */

/** Nom des sorts de niveau 0, par langue de l'interface. */
export const CANTRIP_LABELS: Record<string, string> = { fr: 'Tour de magie', en: 'Cantrip' };

export function cantripLabel(language: string): string {
  return CANTRIP_LABELS[language] ?? CANTRIP_LABELS['fr'];
}

const clean = (value: unknown): string => (value == null ? '' : String(value)).replace(/\s+/g, ' ').trim();

/** Comparaison sans casse ni accents. */
const fold = (text: string): string => text.normalize('NFD').replace(/\p{M}/gu, '').toLowerCase();

const isLetterOrDigit = (char: string): boolean => /[\p{L}\d]/u.test(char);

/** Début de `words` égal à l'une des suites de mots de `heads` (sans casse ni accents) : sa longueur, sinon 0. */
function leadingWords(words: string[], heads: string[][]): number {
  const folded = words.map(fold);
  const found = heads.find(head => head.every((word, i) => folded[i] === word));
  return found ? found.length : 0;
}

/** Noms donnés aux sorts de niveau 0, du plus long au plus court. */
const CANTRIP_NAMES = [
  ['tour', 'de', 'magie'], ['tours', 'de', 'magie'], ['sort', 'mineur'], ['sorts', 'mineurs'],
  ['minor', 'spell'], ['minor', 'spells'], ['cantrip'], ['cantrips'], ['tour'], ['tours']
];

/** Mots d'un niveau, ponctuation de fin de mot mise de côté : « Cantrip, utilitaire » → Cantrip · utilitaire. */
const levelWords = (text: string): string[] => text.split(' ').map(withoutTrailingPunctuation).filter(Boolean);

const PUNCTUATION = new Set([',', ':', ';', '.']);

function withoutTrailingPunctuation(word: string): string {
  let end = word.length;
  while (end > 0 && PUNCTUATION.has(word.charAt(end - 1))) end--;
  return word.slice(0, end);
}

/** Nombre de mots que prend le nom des sorts de niveau 0 en tête du niveau (0 : ce n'en est pas un). */
function cantripLead(text: string): number {
  return leadingWords(levelWords(text), CANTRIP_NAMES);
}

/** Mots qui annoncent un niveau numéroté : « Niveau 3 », « Niv. 3 », « Level 3 ». */
const LEVEL_WORDS = new Set(['niveau', 'niv', 'level', 'lvl']);
/** « Sort de niveau 3 », « Spell of level 3 ». */
const LEVEL_INTROS = [['sort', 'de'], ['sorts', 'de'], ['spell', 'of'], ['spells', 'of']];
/** « 1er », « 3e », « 1st »… */
const ORDINALS = new Set(['er', 're', 'e', 'eme', 'st', 'nd', 'rd', 'th']);

/** Le nombre en tête de `text`, s'il se lit comme un niveau : pas une plage (« 1-3 »), ni un dé (« 1d6 »). */
function leadingLevelNumber(text: string): number | null {
  const digits = /^\d+/.exec(text)?.[0];
  if (!digits) return null;
  const after = text.slice(digits.length);
  if (/^\s*[/–-]\s*\d/.test(after)) return null;
  const suffix = /^\p{L}+/u.exec(after)?.[0] ?? '';
  if (suffix && !ORDINALS.has(fold(suffix))) return null;
  return Number(digits);
}

/** Niveau numéroté : « 3 », « 3e niveau », « Niveau 3, zone », « Sort de niveau 3 » → 3. */
function numberedLevel(text: string): number | null {
  const direct = leadingLevelNumber(text);
  if (direct !== null) return direct;
  let words = levelWords(text);
  words = words.slice(leadingWords(words, LEVEL_INTROS));
  if (!words.length || !LEVEL_WORDS.has(fold(words[0]))) return null;
  return leadingLevelNumber(words.slice(1).join(' '));
}

/** Paliers propres à un système, gardés avec leur mot : « Tier 3 », « Rang 2 », « Cercle 4 ». */
const TIER_WORDS = new Set(['tier', 'rang', 'rank', 'cercle', 'circle', 'palier']);

/** « TIER 3, AOE » → « Tier 3 » : le mot du système et son nombre, sans ce qui suit. */
function tieredLevel(text: string): string | null {
  const words = levelWords(text);
  if (words.length < 2 || !TIER_WORDS.has(fold(words[0]))) return null;
  const number = leadingLevelNumber(words.slice(1).join(' '));
  return number === null ? null : `${capitalize(words[0].toLowerCase())} ${number}`;
}

const ROMAN = /^[IVXLCDM]+$/;

/** « TOUR DE MAGIE » → « Tour de magie » ; un texte déjà en minuscules n'est pas touché. */
function tidyCase(text: string): string {
  const letters = text.replace(/[^\p{L}]/gu, '');
  if (letters.length < 4 || text !== text.toUpperCase()) return text;
  const lowered = text.split(' ').map(word => (ROMAN.test(word) ? word : word.toLowerCase())).join(' ');
  return lowered.charAt(0).toUpperCase() + lowered.slice(1);
}

const capitalize = (text: string): string => text.charAt(0).toUpperCase() + text.slice(1);

/** Le niveau désigne-t-il les sorts de niveau 0 (tour de magie, cantrip…) ? */
export function isCantrip(level: string | null | undefined): boolean {
  return cantripLead(clean(level)) > 0;
}

/** Écriture unique d'un niveau. `cantrip` : nom donné aux sorts de niveau 0. */
export function normalizeLevel(raw: string | null | undefined, cantrip: string): string {
  const text = clean(raw);
  if (!text) return '';
  const lead = cantripLead(text);
  if (lead) {
    const rest = levelWords(text).slice(lead).join(' ');
    return rest && isLetterOrDigit(rest.charAt(0)) ? `${cantrip} ${rest.toLowerCase()}` : cantrip;
  }
  const numbered = numberedLevel(text);
  if (numbered !== null) return String(numbered);
  return tieredLevel(text) ?? tidyCase(text);
}

/** « Sorts de », « Sortilèges », « Spells of »… : toujours retirés en tête d'une école. */
const SCHOOL_HEADS = new Set(['sort', 'sorts', 'sortilege', 'sortileges', 'spell', 'spells']);
/** « École de », « Magie du », « School of »… : retirés seulement avec leur article. */
const SCHOOL_HEADS_LINKED = new Set(['ecole', 'ecoles', 'magie', 'magies', 'liste', 'listes', 'school', 'schools', 'magic']);
/** « Fire spells », « Fire magic » : retirés en fin d'école. */
const SCHOOL_TAILS = new Set(['spell', 'spells', 'magic', 'school']);

/** `words` sans l'article qui les ouvre (« de la », « du », « d' », « of the »…), ou null s'il n'y en a pas. */
function withoutLink(words: string[]): string[] | null {
  if (!words.length) return null;
  const first = fold(words[0]);
  if (first === 'du' || first === 'des') return words.slice(1);
  if (first.startsWith("d'") || first.startsWith('d’')) return [words[0].slice(2), ...words.slice(1)];
  if (first !== 'de' && first !== 'of') return null;
  const second = fold(words[1] ?? '');
  if (second === 'la' || second === 'the') return words.slice(2);
  if (second.startsWith("l'") || second.startsWith('l’')) return [words[1].slice(2), ...words.slice(2)];
  return words.slice(1);
}

/** Une école sans son habillage : « Sorts de foudre » → « Foudre ». */
export function tidySchool(raw: string | null | undefined): string {
  const text = clean(raw);
  if (!text) return '';
  let words = text.split(' ');
  const head = fold(words[0]);
  if (SCHOOL_HEADS.has(head) || SCHOOL_HEADS_LINKED.has(head)) {
    const linked = withoutLink(words.slice(1));
    if (linked) words = linked;
    else if (SCHOOL_HEADS.has(head)) words = words.slice(1);
  }
  if (words.length > 1 && SCHOOL_TAILS.has(fold(words[words.length - 1]))) words = words.slice(0, -1);
  const bare = words.join(' ').trim();
  return capitalize(tidyCase(bare || text));
}

/** Deux écoles de même clé n'en font qu'une : casse, accents et pluriel ignorés. */
function schoolKey(tidy: string): string {
  const key = fold(tidy);
  return key.length > 4 && key.endsWith('s') ? key.slice(0, -1) : key;
}

/**
 * Pour chaque clé, l'écriture retenue. Niveaux : la plus fréquente, sinon la plus courte.
 * Écoles (`shortestFirst`) : la plus courte d'abord — entre « Radiants » et « Radiant », le
 * singulier —, sinon la plus fréquente. À égalité, la première rencontrée.
 */
function canonicalForms(values: string[], keyOf: (value: string) => string, shortestFirst = false): Map<string, string> {
  const counts = new Map<string, Map<string, number>>();
  for (const value of values) {
    if (!value) continue;
    const forms = counts.get(keyOf(value)) ?? new Map<string, number>();
    forms.set(value, (forms.get(value) ?? 0) + 1);
    counts.set(keyOf(value), forms);
  }
  const better = (form: string, count: number, best: string, bestCount: number): boolean => {
    const shorter = form.length < best.length;
    const sameLength = form.length === best.length;
    return shortestFirst
      ? shorter || (sameLength && count > bestCount)
      : count > bestCount || (count === bestCount && shorter);
  };
  const out = new Map<string, string>();
  for (const [key, forms] of counts) {
    let best = '';
    let bestCount = 0;
    for (const [form, count] of forms) {
      if (!best || better(form, count, best, bestCount)) {
        best = form;
        bestCount = count;
      }
    }
    out.set(key, best);
  }
  return out;
}

export interface Harmonized<T> {
  /** Les sorts, dans le même ordre ; un sort inchangé est le même objet qu'en entrée. */
  spells: T[];
  /** Nombre de sorts dont le niveau ou l'école a changé. */
  changed: number;
}

/**
 * Écrit de la même façon les niveaux et les écoles de `spells`.
 *
 * @param cantrip   nom donné aux sorts de niveau 0 (cf. cantripLabel)
 * @param reference sorts déjà là (catalogue, propositions précédentes) : ils ne sont pas
 *                  modifiés, mais leurs écritures comptent pour choisir celle qui est retenue
 */
export function harmonizeSpells<T extends Spell>(spells: T[], cantrip: string, reference: Spell[] = []): Harmonized<T> {
  const levelOf = (spell: Spell) => normalizeLevel(spell.level, cantrip);
  const schoolOf = (spell: Spell) => tidySchool(spell.school);
  const all = [...reference, ...spells];
  const levels = canonicalForms(all.map(levelOf), fold);
  const schools = canonicalForms(all.map(schoolOf), schoolKey, true);

  let changed = 0;
  const out = spells.map(spell => {
    const level = levelOf(spell);
    const school = schoolOf(spell);
    const nextLevel = level ? levels.get(fold(level)) ?? level : '';
    const nextSchool = school ? schools.get(schoolKey(school)) ?? school : '';
    if (nextLevel === clean(spell.level) && nextSchool === clean(spell.school)) return spell;
    changed++;
    return { ...spell, level: nextLevel, school: nextSchool };
  });
  return { spells: out, changed };
}

const NATURAL = new Intl.Collator(undefined, { numeric: true, sensitivity: 'base' });

/** Ordre des niveaux : tours de magie d'abord, puis « 2 » avant « 10 », puis le reste. */
export function compareLevels(a: string, b: string): number {
  const ca = isCantrip(a);
  const cb = isCantrip(b);
  if (ca !== cb) return ca ? -1 : 1;
  return NATURAL.compare(a, b);
}
