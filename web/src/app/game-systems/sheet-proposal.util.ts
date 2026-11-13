import { SheetFieldProposal } from '../services/game-system.model';
import { TemplateField } from '../services/template.model';

/**
 * Proposition d'un modèle de fiche à partir des règles : logique pure de l'éditeur.
 *
 * Règle d'or pour les systèmes déjà utilisés : la proposition ne fait qu'AJOUTER. Les
 * valeurs des fiches sont rangées par nom de champ ; renommer ou retirer un champ
 * existant ferait disparaître ce que les utilisateurs ont déjà saisi.
 */

interface RuleSectionLike {
  title: string;
  content: string;
}

const sameName = (a: string | undefined | null, b: string | undefined | null): boolean =>
  (a ?? '').trim().toLowerCase() === (b ?? '').trim().toLowerCase();

/** Le modèle contient-il déjà un champ de ce nom (insensible à la casse) ? */
export function isAlreadyInSheet(fields: TemplateField[], name: string): boolean {
  return !!name?.trim() && fields.some(f => sameName(f.name, name));
}

/**
 * Ajoute au modèle les champs proposés qui n'y sont pas encore, à la suite des champs
 * existants. Aucun champ existant n'est modifié, retiré ni déplacé.
 */
export function addProposedFields(fields: TemplateField[], proposals: SheetFieldProposal[]): TemplateField[] {
  const out = [...fields];
  for (const p of proposals) {
    const name = p.name?.trim();
    if (!name || isAlreadyInSheet(out, name)) continue;
    out.push(p.type === 'KEY_VALUE_LIST'
      ? { name, type: p.type, layout: null, labels: [...(p.labels ?? [])] }
      : { name, type: p.type, layout: null });
  }
  return out;
}

/**
 * Sections de règles à envoyer : celles de la version affichée si elle a du contenu,
 * sinon celles de l'autre version (un système importé dans une seule langue).
 */
export function rulesForProposal<T extends RuleSectionLike>(displayed: T[], other: T[]): { title: string; content: string }[] {
  const filled = (sections: T[]) => sections
    .filter(s => s.title?.trim() && s.content?.trim())
    .map(s => ({ title: s.title.trim(), content: s.content.trim() }));
  const current = filled(displayed);
  return current.length ? current : filled(other);
}
