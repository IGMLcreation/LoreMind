import { RuleTrainingSection } from '../../services/rule-training.model';

/**
 * Entraînement aux règles : logique pure de l'écran (progression par section, ordre de
 * priorité, sections conseillées).
 *
 * La progression est rangée dans le navigateur, par système de jeu, comme les épingles de
 * l'onglet « Règles » : rien n'est enregistré dans la campagne ni dans le système.
 */

/** Nombre maximal de scènes par série (le Core applique la même borne). */
export const MAX_TRAINING_SCENES = 8;
/** Taille de règles lue par l'IA pour une série (le Core applique la même borne). */
export const MAX_TRAINING_RULES_CHARS = 24_000;
/** Part maximale d'une section dans une série. */
export const MAX_TRAINING_SECTION_CHARS = 9_000;

export type DrillOutcome = 'known' | 'review';

/** Ce que le MJ a fait d'une section : situations vues, et sa dernière note. */
export interface SectionProgress {
  seen: number;
  last: DrillOutcome;
}

/** Progression par titre de section (le titre survit aux réimports, pas le rang). */
export type TrainingProgress = Record<string, SectionProgress>;

export type SectionState = 'review' | 'new' | 'seen';

const storageKey = (gameSystemId: string) => `loremind.ruleTraining.progress.${gameSystemId}`;

function isProgress(value: unknown): value is SectionProgress {
  const v = value as Partial<SectionProgress> | null;
  return !!v && typeof v.seen === 'number' && v.seen > 0 && (v.last === 'known' || v.last === 'review');
}

/** Progression enregistrée pour ce système (vide si le stockage est indisponible ou abîmé). */
export function readProgress(gameSystemId: string | null | undefined, storage: Storage = localStorage): TrainingProgress {
  if (!gameSystemId) return {};
  try {
    const parsed: unknown = JSON.parse(storage.getItem(storageKey(gameSystemId)) ?? '{}');
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) return {};
    return Object.fromEntries(Object.entries(parsed).filter(([, value]) => isProgress(value))) as TrainingProgress;
  } catch {
    return {};
  }
}

export function writeProgress(gameSystemId: string | null | undefined, progress: TrainingProgress,
                              storage: Storage = localStorage): void {
  if (!gameSystemId) return;
  try {
    storage.setItem(storageKey(gameSystemId), JSON.stringify(progress));
  } catch {
    // Stockage indisponible (navigation privée…) : la progression vaut pour cet affichage seulement.
  }
}

/**
 * Note une situation de cette section (ne modifie pas l'objet reçu).
 *
 * @param flaggedThisSeries la section a déjà reçu un « À revoir » dans la série en cours :
 *   elle le garde, même si une autre de ses situations est réussie ensuite. Une série
 *   entièrement réussie, plus tard, lèvera l'étiquette.
 */
export function recordOutcome(progress: TrainingProgress, section: string, outcome: DrillOutcome,
                              flaggedThisSeries = false): TrainingProgress {
  const title = section?.trim();
  if (!title) return progress;
  const last: DrillOutcome = flaggedThisSeries ? 'review' : outcome;
  return { ...progress, [title]: { seen: (progress[title]?.seen ?? 0) + 1, last } };
}

export function sectionState(progress: TrainingProgress, title: string): SectionState {
  const entry = progress[title];
  if (!entry) return 'new';
  return entry.last === 'review' ? 'review' : 'seen';
}

const RANK: Record<SectionState, number> = { review: 0, new: 1, seen: 2 };

/**
 * Ordre d'envoi des sections : à revoir d'abord, puis jamais travaillées, puis les moins
 * vues. À égalité, l'ordre du livre est conservé. Les premières sont sûres d'être lues
 * quand la série ne peut pas tout prendre.
 */
export function orderByPriority(titles: string[], progress: TrainingProgress): string[] {
  return titles
    .map((title, index) => ({ title, index }))
    .sort((a, b) =>
      RANK[sectionState(progress, a.title)] - RANK[sectionState(progress, b.title)]
      || (progress[a.title]?.seen ?? 0) - (progress[b.title]?.seen ?? 0)
      || a.index - b.index)
    .map(entry => entry.title);
}

/**
 * Sections conseillées pour ces types de scène (aucune scène : une scène générique). Si
 * aucun titre ne correspond (règles découpées avec des titres maison), toutes le sont.
 */
export function suggestedTitles(sections: RuleTrainingSection[], sceneTypes: string[]): string[] {
  const types = new Set(sceneTypes.length ? sceneTypes : ['GENERIC']);
  const suggested = sections.filter(s => s.suggestedFor.some(t => types.has(t))).map(s => s.title);
  return suggested.length ? suggested : sections.map(s => s.title);
}

/** Les sections cochées dépassent-elles ce qu'une série peut lire ? */
export function exceedsBudget(sections: RuleTrainingSection[], selected: ReadonlySet<string>): boolean {
  const total = sections
    .filter(s => selected.has(s.title))
    .reduce((sum, s) => sum + Math.min(s.chars, MAX_TRAINING_SECTION_CHARS), 0);
  return total > MAX_TRAINING_RULES_CHARS;
}
