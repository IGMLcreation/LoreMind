/**
 * Types de l'import de PDF de campagne (arbre arc → chapitre → scène).
 * Jumeaux des records Java (CampaignImportProposal / CampaignImportProgress).
 */

export interface RoomProposal {
  name: string;
  description: string;
  enemies: string;
  loot: string;
}

export interface SceneProposal {
  name: string;
  description: string;
  /** Texte d'encadré « à lire aux joueurs ». */
  playerNarration: string;
  /** Secrets / développement MJ. */
  gmNotes: string;
  /** Non vide ⇒ la scène est un lieu explorable (donjon). */
  rooms: RoomProposal[];
  /** ID si la scène existe déjà (revue pré-chargée) ; absent = à créer. */
  existingId?: string | null;
}

export interface ChapterProposal {
  name: string;
  description: string;
  scenes: SceneProposal[];
  existingId?: string | null;
}

export type ArcKind = 'LINEAR' | 'HUB';

export interface ArcProposal {
  name: string;
  description: string;
  type: ArcKind;
  chapters: ChapterProposal[];
  existingId?: string | null;
}

/** PNJ/créature notable détecté dans le PDF (PNJ nommés, boss). */
export interface NpcProposal {
  name: string;
  description: string;
}

export interface CampaignImportProposal {
  arcs: ArcProposal[];
  /** PNJ cochés à la revue (créés comme Npc de la campagne à l'apply). */
  npcs?: NpcProposal[];
}

/**
 * Compte rendu d'un import découpé d'après la structure du livre (absent si l'IA a
 * reconstruit l'arborescence).
 */
export interface CampaignImportOutcome {
  /** 'bookmarks' (table des matières du PDF) ou 'headings' (titres repérés). */
  splitMethod?: string | null;
  sourceLanguage?: string | null;
  /** Textes restés dans la langue du livre faute de traduction. */
  untranslated: number;
  /** Lots de scènes pour lesquels l'IA n'a pas rendu ses aides. */
  skippedAids: number;
  /** Les passes de l'IA n'ont pas abouti : campagne livrée avec le seul texte du livre. */
  aiInterrupted: boolean;
}

/** Récapitulatif renvoyé après création effective des entités. */
export interface CampaignImportApplyResult {
  arcsCreated: number;
  chaptersCreated: number;
  scenesCreated: number;
  npcsCreated: number;
}

/**
 * Évènements du flux SSE d'import streamé.
 * - progress : avancement (total=0 ⇒ extraction en cours).
 * - status   : message d'attente lisible (fournisseur saturé → retry, morceau
 *              re-découpé, morceau ignoré…) — feedback live pour l'utilisateur.
 * - done     : arbre proposé (à réviser).
 * - error    : message d'erreur côté serveur.
 */
export type CampaignImportStreamEvent =
  | { type: 'status'; message: string }
  | {
      type: 'progress';
      current: number;
      total: number;
      pageCount: number;
      ocrPageCount: number;
      arcCount: number;
      chapterCount: number;
      sceneCount: number;
      npcCount: number;
    }
  | { type: 'done'; arcs: ArcProposal[]; npcs: NpcProposal[]; outcome?: CampaignImportOutcome | null }
  | { type: 'error'; message: string };
