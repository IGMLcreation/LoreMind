import { LinkType, SceneType } from './campaign.model';

/**
 * Squelette d'aventure produit par une méthode guidée (Mentor d'écriture, phase M3),
 * envoyé à POST /api/campaigns/{id}/guided-skeleton. Miroir du record Java `GuidedSkeleton`.
 */
export interface GuidedChapterSpec {
  name: string;
  description?: string | null;
  playerObjectives?: string | null;
  narrativeStakes?: string | null;
  /** Notes réservées au MJ (vérité cachée, plan complet du méchant). */
  gmNotes?: string | null;
}

export interface GuidedSceneSpec {
  name: string;
  description?: string | null;
  type: SceneType;
  location?: string | null;
  choicesConsequences?: string | null;
  gmSecretNotes?: string | null;
  enemies?: string | null;
  /** Rôle de la scène dans la méthode (= identifiant de son étape : « room3 », « conclusion »…). */
  role?: string | null;
}

export interface GuidedSkeleton {
  /** Arc linéaire existant… */
  arcId?: string | null;
  /** …ou nom du nouvel arc (exactement l'un des deux). */
  newArcName?: string | null;
  chapter: GuidedChapterSpec;
  scenes: GuidedSceneSpec[];
  linkSequentially: boolean;
  linkLabel?: string | null;
  /** Liens explicites entre scènes (indices dans `scenes`) : réseau d'une enquête. */
  links?: GuidedLinkSpec[] | null;
  /** Horloge créée dans chaque partie de la campagne (plan du méchant). */
  clock?: GuidedClockSpec | null;
  /** Identifiant de la méthode suivie : gardé sur le chapitre, avec le rôle de chaque scène. */
  method?: string | null;
  /** Créer une quête plutôt qu'un chapitre (`arcId` = arc de quêtes, ou absent : quête libre). */
  asQuest?: boolean | null;
  /** Chapitre vide de `arcId` à remplir au lieu d'en créer un (campagne « à plat »). */
  intoChapterId?: string | null;
}

export interface GuidedLinkSpec {
  from: number;
  to: number;
  label?: string | null;
  kind: LinkType;
}

export interface GuidedClockSpec {
  name: string;
  description?: string | null;
  segments: number;
}

export interface GuidedSkeletonResult {
  arcId: string;
  chapterId: string;
  sceneIds: string[];
  /** Horloges créées (une par partie de la campagne). */
  clocks?: number;
  /** Quête créée (placement en quête) ; `arcId` / `chapterId` désignent alors son conteneur de scènes. */
  questId?: string | null;
}
