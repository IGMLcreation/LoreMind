/** Entraînement aux règles : ce que l'écran propose, une série, la comparaison d'une réponse. */

export type RuleTrainingStatus = 'READY' | 'NO_SYSTEM' | 'NO_RULES';

/**
 * Section de règles proposée au choix. `suggestedFor` : types de scène qui la précochent.
 * `otherLanguage` : son texte est rédigé dans l'autre langue que l'interface (livre importé
 * en version originale) ; elle n'est proposée que si le MJ le demande.
 */
export interface RuleTrainingSection {
  title: string;
  chars: number;
  suggestedFor: string[];
  otherLanguage?: boolean;
}

export interface RuleTrainingScene {
  id: string;
  name: string;
  type: string;
}

/** Aventure (ou espace de scènes d'une quête annexe) et ses scènes. */
export interface RuleTrainingAdventure {
  id: string;
  arcId: string;
  name: string;
  sideQuest: boolean;
  scenes: RuleTrainingScene[];
}

export interface RuleTrainingOptions {
  status: RuleTrainingStatus;
  gameSystemId: string | null;
  gameSystemName: string;
  sections: RuleTrainingSection[];
  adventures: RuleTrainingAdventure[];
}

export interface RuleDrillSeriesRequest {
  sceneIds: string[];
  /** Sections à travailler, par ordre de priorité. */
  sectionTitles: string[];
  /** Situations déjà posées, à ne pas reposer. */
  avoid: string[];
}

/**
 * Une situation et son corrigé. `excerpt` est un passage des règles, retrouvé mot pour mot
 * dans la section `section` ; `ruling` est la lecture qu'en fait l'IA.
 */
export interface RuleDrill {
  sceneId: string | null;
  sceneName: string;
  situation: string;
  section: string;
  excerpt: string;
  ruling: string;
}

export interface RuleDrillSeries {
  gameSystemName: string;
  drills: RuleDrill[];
  /** Sections réellement lues par l'IA pour cette série. */
  sections: string[];
  /** Situations écartées : leur citation ne figurait pas dans les règles. */
  dropped: number;
}

export interface RuleDrillReviewRequest {
  section: string;
  situation: string;
  excerpt: string;
  ruling: string;
  answer: string;
}

export type RuleDrillVerdict = 'right' | 'partial' | 'off';

export interface RuleDrillReview {
  verdict: RuleDrillVerdict;
  feedback: string;
}
