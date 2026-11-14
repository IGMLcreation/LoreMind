import { Spell } from '../services/spell.model';
import { TemplateField } from '../services/template.model';
import { compareLevels } from './spell-harmonize.util';

/**
 * Catalogue de sorts : logique pure de l'onglet « Sorts » (recherche, filtres, tri, contrôle
 * avant enregistrement). Le composant ne fait qu'afficher.
 */

/** Un sort en cours d'édition : replié ou non dans la liste. */
export interface SpellDraft extends Spell {
  collapsed: boolean;
}

export interface SpellFilter {
  /** Cherché dans le nom, la description et les valeurs. */
  text: string;
  /** Niveau exact, ou '' pour tous. */
  level: string;
  /** École exacte, ou '' pour toutes. */
  school: string;
}

export const NO_FILTER: SpellFilter = { text: '', level: '', school: '' };

/** « 2 » avant « 10 », « Rang II » après « Rang I », sans tenir compte de la casse ni des accents. */
const NATURAL = new Intl.Collator(undefined, { numeric: true, sensitivity: 'base' });

/** Un champ « nombre » rend un nombre, pas une chaîne : tout passe par ici. */
const clean = (value: unknown): string => (value == null ? '' : String(value)).trim();

export function newSpell(): SpellDraft {
  return { name: '', level: '', school: '', description: '', values: {}, collapsed: false };
}

export function toDraft(spell: Spell): SpellDraft {
  return {
    id: spell.id ?? null,
    name: spell.name ?? '',
    level: spell.level ?? '',
    school: spell.school ?? '',
    description: spell.description ?? '',
    values: { ...(spell.values ?? {}) },
    collapsed: true
  };
}

/** Un sort resté entièrement vide (ajouté puis abandonné) : il n'est pas enregistré. */
export function isEmptySpell(spell: Spell): boolean {
  return !clean(spell.name) && !clean(spell.level) && !clean(spell.school) && !clean(spell.description)
    && Object.values(spell.values ?? {}).every(v => !clean(v));
}

/** Premier sort rempli mais sans nom : il bloque l'enregistrement. */
export function firstUnnamedSpell<T extends Spell>(spells: T[]): T | null {
  return spells.find(s => !clean(s.name) && !isEmptySpell(s)) ?? null;
}

/** Ce qui part à l'enregistrement : sorts non vides, textes nettoyés, valeurs vides retirées. */
export function toPayload(spells: Spell[]): Spell[] {
  return spells.filter(s => !isEmptySpell(s)).map(s => ({
    id: s.id ?? null,
    name: clean(s.name),
    level: clean(s.level) || null,
    school: clean(s.school) || null,
    description: clean(s.description) || null,
    values: Object.fromEntries(Object.entries(s.values ?? {})
      .map(([key, value]) => [key, clean(value)] as const)
      .filter(([, value]) => value))
  }));
}

export function matchesFilter(spell: Spell, filter: SpellFilter): boolean {
  if (filter.level && clean(spell.level) !== filter.level) return false;
  if (filter.school && clean(spell.school) !== filter.school) return false;
  const needle = filter.text.trim().toLowerCase();
  if (!needle) return true;
  return [spell.name, spell.description, ...Object.values(spell.values ?? {})]
    .some(text => clean(text).toLowerCase().includes(needle));
}

export function filterSpells<T extends Spell>(spells: T[], filter: SpellFilter): T[] {
  return spells.filter(s => matchesFilter(s, filter));
}

export function isFiltering(filter: SpellFilter): boolean {
  return !!(filter.text.trim() || filter.level || filter.school);
}

/**
 * Niveaux (ou écoles) présents dans le catalogue, sans doublon, dans l'ordre naturel ; pour
 * les niveaux, les tours de magie passent avant le niveau 1.
 */
export function distinctValues(spells: Spell[], key: 'level' | 'school'): string[] {
  return [...new Set(spells.map(s => clean(s[key])).filter(Boolean))]
    .sort(key === 'level' ? compareLevels : NATURAL.compare);
}

/**
 * Catalogue rangé par niveau puis par nom (nouvelle liste). Les tours de magie viennent avant
 * le niveau 1 et les sorts sans niveau vont à la fin ; à égalité, l'ordre d'origine est gardé.
 */
export function sortByLevelThenName<T extends Spell>(spells: T[]): T[] {
  return spells
    .map((spell, index) => ({ spell, index }))
    .sort((a, b) => {
      const la = clean(a.spell.level);
      const lb = clean(b.spell.level);
      if (!la !== !lb) return la ? -1 : 1;
      return compareLevels(la, lb) || NATURAL.compare(clean(a.spell.name), clean(b.spell.name)) || a.index - b.index;
    })
    .map(entry => entry.spell);
}

/** Début de la description, sur une ligne, pour la carte repliée. */
export function summary(spell: Spell, max = 140): string {
  const text = clean(spell.description).replace(/\s+/g, ' ');
  return text.length > max ? text.slice(0, max).trimEnd() + '…' : text;
}

/** Champs du modèle utilisables dans un sort : ceux qui ont un nom. */
export function usableFields(template: TemplateField[]): TemplateField[] {
  return template.filter(f => clean(f.name));
}

/** Le modèle a-t-il un champ sans nom ou en double (sans tenir compte de la casse) ? */
export function hasInvalidField(template: TemplateField[]): boolean {
  const seen = new Set<string>();
  for (const field of template) {
    const name = clean(field.name).toLowerCase();
    if (!name || seen.has(name)) return true;
    seen.add(name);
  }
  return false;
}
