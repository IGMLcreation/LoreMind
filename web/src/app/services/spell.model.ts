import { TemplateField } from './template.model';

/**
 * Catalogue de sorts d'un système de jeu. Miroir de SpellCatalogController (backend).
 *
 * Un sort porte des champs communs à tous les systèmes (nom, niveau, école, description) et
 * les valeurs des champs propres au système, dont la liste est le « modèle de sort ».
 */
export interface Spell {
  /** Absent tant que le sort n'a pas été enregistré. */
  id?: string | null;
  name: string;
  /** Niveau, rang ou cercle : texte libre (« 3 », « Tour de magie »). */
  level?: string | null;
  /** École, liste ou tradition, pour classer. */
  school?: string | null;
  description?: string | null;
  /** Valeurs des champs du modèle de sort : nom du champ → valeur. */
  values: Record<string, string>;
}

export interface SpellCatalog {
  /** Modèle de sort : champs propres au système (texte ou nombre). */
  template: TemplateField[];
  /** Sorts, dans l'ordre du catalogue. */
  spells: Spell[];
}

/** Demande de relevé : UN morceau de règles et les champs à remplir pour chaque sort. */
export interface SpellProposalRequest {
  systemName: string;
  sectionTitle: string;
  text: string;
  fields: TemplateField[];
  /** Noms déjà dans le catalogue ou déjà proposés. */
  avoid: string[];
}

/**
 * Un sort relevé dans les règles par l'IA. Son nom et le passage `excerpt` ont été retrouvés
 * dans le texte envoyé ; la description et les valeurs restent à relire.
 */
export interface ProposedSpell {
  name: string;
  level: string;
  school: string;
  description: string;
  values: Record<string, string>;
  excerpt: string;
}

export interface SpellProposalResponse {
  spells: ProposedSpell[];
  /** Sorts écartés : leur nom ou leur passage ne figurait pas dans le texte. */
  dropped: number;
}
