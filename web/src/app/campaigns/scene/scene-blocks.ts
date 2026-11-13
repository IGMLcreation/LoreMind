import { SceneType } from '../../services/campaign.model';
import { addableOf, visibleOf } from '../entity-blocks';

/**
 * Éditeur de scène en « noyau + rubriques » (logique pure, testée sans Angular ; principe
 * commun à toutes les fiches dans `entity-blocks.ts`).
 *
 * Le NOYAU est toujours là : nom, type, ce qui se passe, narration aux joueurs, notes du MJ,
 * choix et sorties. Ce sont les champs que l'appli comprend (relecture, méthodes guidées).
 *
 * Les RUBRIQUES sont optionnelles, et c'est le TYPE de scène qui choisit celles qu'on
 * propose d'office : un combat propose ses ennemis, un lieu ses pièces.
 */
export type SceneBlock =
  | 'context' | 'combat' | 'rooms' | 'battlemap' | 'illustrations' | 'lore' | 'purpose' | 'icon';

/** Toutes les rubriques, dans leur ordre d'affichage. */
export const SCENE_BLOCKS: SceneBlock[] =
  ['context', 'combat', 'rooms', 'battlemap', 'illustrations', 'lore', 'purpose', 'icon'];

/** Titre d'une rubrique : celui de sa section, pour ne pas la nommer de deux façons. */
export const SCENE_BLOCK_LABELS: Record<SceneBlock, string> = {
  context: 'sceneEdit.contextSectionTitle',
  combat: 'sceneEdit.combatSectionTitle',
  rooms: 'sceneEdit.dungeonSectionTitle',
  battlemap: 'sceneEdit.battlemapLabel',
  illustrations: 'sceneEdit.illustrationsLabel',
  lore: 'sceneEdit.loreSectionTitle',
  purpose: 'sceneEdit.purposeLabel',
  icon: 'sceneEdit.iconLabel'
};

/** Rubriques proposées d'office selon le type de scène. */
const BLOCKS_BY_TYPE: Record<SceneType, SceneBlock[]> = {
  GENERIC: ['context'],
  LOCATION: ['context', 'rooms'],
  ENCOUNTER: ['combat', 'battlemap'],
  NPC: ['context'],
  EVENT: [],
  REVELATION: []
};

/** Rubrique visée par un lien « Corriger » / « Voir » (`?focus=`), si c'en est une. */
const BLOCK_BY_FOCUS: Record<string, SceneBlock> = { combat: 'combat', rooms: 'rooms' };

export function defaultBlocks(type: SceneType | null | undefined): SceneBlock[] {
  return BLOCKS_BY_TYPE[type ?? 'GENERIC'] ?? [];
}

/**
 * Rubriques à afficher, dans l'ordre : celles du type, celles déjà montrées pendant cette
 * édition (remplies au chargement ou ajoutées à la main : elles ne disparaissent pas si on
 * les vide), celles qui ont du contenu, et celle que vise le lien d'arrivée.
 */
export function visibleBlocks(type: SceneType | null | undefined, shown: Iterable<SceneBlock>,
                              filled: Iterable<SceneBlock>, focus: string | null = null): SceneBlock[] {
  return visibleOf(SCENE_BLOCKS, defaultBlocks(type), shown, filled, focus ? BLOCK_BY_FOCUS[focus] : null);
}

/** Rubriques encore proposables (les pages du Lore seulement si la campagne a un univers). */
export function addableBlocks(visible: SceneBlock[], hasLore: boolean): SceneBlock[] {
  return addableOf(SCENE_BLOCKS, visible, hasLore ? [] : ['lore']);
}
