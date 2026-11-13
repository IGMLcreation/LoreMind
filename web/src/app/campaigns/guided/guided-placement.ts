import { Arc, Chapter, Scene } from '../../services/campaign.model';
import { flatContainer, implicitArc } from '../flat-structure';

/**
 * Où ranger l'aventure d'une méthode guidée quand le contexte le dit déjà (logique pure,
 * testée sans Angular). Trois cas, du plus explicite au plus implicite :
 *  - l'assistant est ouvert depuis un arc (`?arc=`) : arc linéaire → chapitre de cet arc ;
 *    arc de quêtes (HUB) → quête de cet arc ;
 *  - la campagne n'a aucun arc : un premier arc est créé d'office ;
 *  - la campagne est « à plat » (un seul arc d'un seul chapitre, tous deux vides de texte) :
 *    l'aventure va dans cet arc, et remplit son chapitre s'il n'a encore aucune scène ;
 *  - la campagne n'a que son arc créé d'office (`implicitArc`) : l'aventure s'y ajoute.
 * Dans les trois derniers cas le MJ n'a jamais vu la notion d'arc : on ne la lui impose pas.
 */

export type PlacementMode = 'existing' | 'quest' | 'new';

export interface PlacementContext {
  mode: PlacementMode;
  /** Arc visé (`existing` / `quest`) ; absent pour `new`. */
  arc?: Arc;
  /** Campagne encore simple : on ne parle pas d'arc au MJ. */
  simple: boolean;
  /** Chapitre vide de l'arc, à remplir plutôt qu'à doubler (campagne « à plat »). */
  emptyChapter?: Chapter;
}

/** Ce qu'il faut connaître de la campagne (sous-ensemble de l'arbre agrégé). */
export interface PlacementTree {
  arcs: Arc[];
  chaptersByArc: Record<string, Chapter[]>;
  scenesByChapter: Record<string, Scene[]>;
}

export function placementContext(tree: PlacementTree, contextArcId: string | null): PlacementContext | null {
  const lone = implicitArc(tree.arcs);
  // Ouvert depuis l'arc créé d'office : c'est le cas « campagne simple », traité plus bas.
  const arc = contextArcId && contextArcId !== lone?.id ? tree.arcs.find(a => a.id === contextArcId) : undefined;
  if (arc && (arc.type ?? 'LINEAR') === 'LINEAR') return { mode: 'existing', arc, simple: false };
  if (arc && arc.type === 'HUB') return { mode: 'quest', arc, simple: false };

  if (tree.arcs.every(a => a.type === 'SYSTEM')) return { mode: 'new', simple: true };

  const flat = flatContainer(tree.arcs, tree.chaptersByArc);
  if (!flat) return lone ? { mode: 'existing', arc: lone, simple: true } : null;
  const hasScenes = (tree.scenesByChapter[flat.chapter.id ?? ''] ?? []).length > 0;
  return { mode: 'existing', arc: flat.arc, simple: true, emptyChapter: hasScenes ? undefined : flat.chapter };
}
