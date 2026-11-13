import { Spell } from '../../services/spell.model';

/**
 * Sorts connus d'une fiche : logique pure (sorts retrouvés dans le catalogue, sorts à
 * proposer à l'ajout).
 */

/** Nombre de sorts proposés à l'ajout sans défilement. */
export const MAX_SUGGESTIONS = 8;

/**
 * Sorts connus, dans l'ordre choisi. Un identifiant absent du catalogue (sort d'un autre
 * système, après un changement de système de la campagne) est laissé de côté.
 */
export function knownSpells(catalogue: Spell[], spellIds: string[]): Spell[] {
  const byId = new Map(catalogue.filter(s => s.id).map(s => [String(s.id), s]));
  return spellIds.map(id => byId.get(id)).filter((s): s is Spell => !!s);
}

/** Sorts du catalogue que la fiche ne connaît pas encore et qui correspondent à la recherche. */
export function addableSpells(catalogue: Spell[], spellIds: string[], query: string): Spell[] {
  const known = new Set(spellIds);
  const needle = query.trim().toLowerCase();
  return catalogue.filter(s => s.id && !known.has(String(s.id))
    && (!needle || [s.name, s.level, s.school].some(text => (text ?? '').toLowerCase().includes(needle))));
}

/** Deux listes d'identifiants sont-elles les mêmes, dans le même ordre ? */
export function sameIds(a: string[], b: string[]): boolean {
  return a.length === b.length && a.every((id, index) => id === b[index]);
}
