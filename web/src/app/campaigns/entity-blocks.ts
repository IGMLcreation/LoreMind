/**
 * Fiches de campagne en « noyau + rubriques » (logique pure, testée sans Angular).
 *
 * Le NOYAU d'une fiche est toujours affiché : ce sont les champs que l'appli comprend
 * (relecture, méthodes guidées, bilan de préparation). Les RUBRIQUES sont optionnelles :
 * on ne montre que celles que la fiche appelle d'office, celles qui ont déjà du contenu et
 * celles que l'auteur a demandées. Les autres attendent dans « Ajouter une rubrique ».
 *
 * Règle d'or, pour les campagnes déjà écrites : rien de rempli n'est jamais caché. Aucune
 * donnée ne change — les champs restent ceux de la fiche, seul l'affichage est allégé.
 *
 * Les rubriques d'une scène dépendent de son type : voir `scene/scene-blocks.ts`.
 */

/** Rubrique proposée dans « Ajouter une rubrique » : son identifiant et la clé i18n de son titre. */
export interface BlockChoice {
  id: string;
  labelKey: string;
}

/**
 * Rubriques à afficher, dans l'ordre de `all` : celles proposées d'office, celles déjà
 * montrées pendant cette édition, celles qui ont du contenu, et celle visée par le lien
 * d'arrivée (`?focus=`).
 */
export function visibleOf<B extends string>(all: readonly B[], defaults: Iterable<B>, shown: Iterable<B>,
                                            filled: Iterable<B>, focused?: B | null): B[] {
  const wanted = new Set<B>([...defaults, ...shown, ...filled]);
  if (focused) wanted.add(focused);
  return all.filter(b => wanted.has(b));
}

/** Rubriques encore proposables : ni affichées, ni sans objet sur cette fiche. */
export function addableOf<B extends string>(all: readonly B[], visible: readonly B[],
                                            unavailable: Iterable<B> = []): B[] {
  const out = new Set<B>(unavailable);
  return all.filter(b => !visible.includes(b) && !out.has(b));
}

/** Les rubriques dont l'état « rempli » est vrai. */
export function filledOf<B extends string>(state: Record<B, boolean>): B[] {
  return (Object.keys(state) as B[]).filter(b => state[b]);
}

export function choicesOf<B extends string>(blocks: readonly B[], labels: Record<B, string>): BlockChoice[] {
  return blocks.map(id => ({ id, labelKey: labels[id] }));
}

/**
 * Ce que l'auteur a vu et demandé pendant l'édition d'une fiche : une rubrique affichée au
 * chargement (elle avait du contenu) ou ajoutée à la main reste là, même une fois vidée —
 * elle ne disparaît pas sous le curseur.
 */
export class BlockState<B extends string> {
  private readonly shown = new Set<B>();
  private readonly added = new Set<B>();

  /** À l'ouverture de la fiche : repart des rubriques qui ont du contenu. */
  reset(filled: Iterable<B>): void {
    this.shown.clear();
    this.added.clear();
    for (const b of filled) this.shown.add(b);
  }

  /** L'auteur demande une rubrique : elle s'affiche, dépliée. */
  add(block: B): void {
    this.shown.add(block);
    this.added.add(block);
  }

  isAdded(block: B): boolean {
    return this.added.has(block);
  }

  get shownBlocks(): B[] {
    return [...this.shown];
  }
}

// ───────────────────────────── Arc ─────────────────────────────
// Noyau : nom, synopsis, structure, thèmes et enjeux, histoire cachée et accroches
// (la relecture lit les enjeux et les accroches).

export type ArcBlock = 'gmNotes' | 'rewardsResolution' | 'illustrations' | 'lore' | 'icon';
export const ARC_BLOCKS: ArcBlock[] = ['gmNotes', 'rewardsResolution', 'illustrations', 'lore', 'icon'];
export const ARC_BLOCK_LABELS: Record<ArcBlock, string> = {
  gmNotes: 'arcEdit.gmNotesSectionTitle',
  rewardsResolution: 'arcEdit.rewardsResolutionSectionTitle',
  illustrations: 'arcEdit.illustrationsLabel',
  lore: 'arcEdit.relatedPagesLabel',
  icon: 'arcEdit.iconLabel'
};

// ───────────────────────────── Chapitre ─────────────────────────────
// Noyau : nom, synopsis, objectifs et enjeux (la relecture lit les enjeux).

export type ChapterBlock = 'gmNotes' | 'illustrations' | 'lore' | 'icon';
export const CHAPTER_BLOCKS: ChapterBlock[] = ['gmNotes', 'illustrations', 'lore', 'icon'];
export const CHAPTER_BLOCK_LABELS: Record<ChapterBlock, string> = {
  gmNotes: 'chapterEdit.gmNotesSectionTitle',
  illustrations: 'chapterEdit.illustrations',
  lore: 'chapterEdit.relatedPages',
  icon: 'chapterEdit.icon'
};

// ───────────────────────────── Quête ─────────────────────────────
// Noyau : nom, synopsis, objectifs et enjeux, conditions de déblocage (le propre d'une quête).

export type QuestBlock = 'nodes' | 'gmNotes' | 'illustrations' | 'lore' | 'icon';
export const QUEST_BLOCKS: QuestBlock[] = ['nodes', 'gmNotes', 'illustrations', 'lore', 'icon'];
export const QUEST_BLOCK_LABELS: Record<QuestBlock, string> = {
  nodes: 'questEdit.nodesSectionTitle',
  gmNotes: 'questEdit.gmNotesSectionTitle',
  illustrations: 'questEdit.illustrationsLabel',
  lore: 'questEdit.relatedPagesLabel',
  icon: 'questEdit.iconLabel'
};
