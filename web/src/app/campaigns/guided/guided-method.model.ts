import { GuidedChapterSpec, GuidedClockSpec, GuidedSceneSpec } from '../../services/guided-skeleton.model';
import { LinkType, SceneType } from '../../services/campaign.model';

/**
 * Définition d'une méthode guidée (Mentor d'écriture, phases M3/M5). L'assistant
 * `guided-wizard` est générique : il affiche les étapes d'une méthode et lui délègue
 * la construction du squelette. Ajouter une méthode = un fichier de définition + ses
 * textes i18n (`guided.<i18nKey>.*`) + son entrée dans `GUIDED_METHODS`.
 *
 * Conventions i18n (préfixe `guided.<i18nKey>.`) :
 *  - `name`, `tagline`                          : présentation de la méthode ;
 *  - `steps.<stepId>.title|why|example`         : chaque étape (pourquoi + exemple, posture mentor) ;
 *  - `fields.<fieldKey>.label|placeholder`      : chaque champ (`fieldKey` peut contenir des points) ;
 *  - `options.<fieldKey>.<option>`              : libellés des choix ;
 *  - `defaults.<fieldKey>`                      : valeur proposée d'office (ex. nom d'une salle).
 *
 * Rôles : chaque scène produite porte un `role`, égal à l'identifiant de l'étape qui la
 * décrit (`room3`, `conclusion`…). Le chapitre garde la méthode et les scènes leur rôle : la
 * méthode reste visible après la création (vue du chapitre, écrans de scène, relecture). Le
 * titre et le « pourquoi » d'un rôle sont donc ceux de son étape (`steps.<role>.*`), son nom
 * par défaut `defaults.<role>.name`.
 */

/** Réponses du MJ, par clé de champ. */
export type GuidedAnswers = Record<string, string>;

export interface GuidedField {
  key: string;
  kind: 'text' | 'textarea' | 'choice';
  required?: boolean;
  /** Valeurs possibles d'un champ `choice` (la 1re est sélectionnée par défaut). */
  options?: string[];
  /** Pré-remplir avec `defaults.<key>` (traduit) à la première visite. */
  prefilled?: boolean;
  /** Sujet du coach d'écriture (💡) associé, ex. `scene.choices`. */
  coachTopic?: string;
}

export interface GuidedStep {
  id: string;
  /** `placement` : où ranger l'aventure ; `form` : questions ; `review` : récapitulatif. */
  kind: 'placement' | 'form' | 'review';
  fields?: GuidedField[];
  /**
   * Étape de placement qui présente aussi la méthode : elle reste affichée même quand le
   * placement est déjà décidé par le contexte (sinon elle est sautée).
   */
  intro?: boolean;
}

/** Ce que la méthode produit à partir des réponses (le placement est ajouté par l'assistant). */
export interface GuidedDraft {
  chapter: GuidedChapterSpec;
  scenes: GuidedSceneSpec[];
  /**
   * Liens propres à la méthode (réseau d'enquête). Absent : l'assistant propose de relier
   * les scènes en chaîne. Le libellé est une clé i18n relative à la méthode (`links.<clé>`).
   */
  links?: GuidedDraftLink[];
  /** Pas de chaînage proposé (les scènes sont des événements que le MJ déclenche). */
  noChain?: boolean;
  /** Horloge à créer dans chaque partie. */
  clock?: GuidedClockSpec;
}

export interface GuidedDraftLink {
  from: number;
  to: number;
  kind: LinkType;
  /** Clé sous `guided.<i18nKey>.links.` */
  labelKey: string;
}

export interface GuidedMethod {
  /** Identifiant d'URL (`/campaigns/:id/guided/:method`). */
  id: string;
  /** Préfixe i18n sous `guided.`. */
  i18nKey: string;
  steps: GuidedStep[];
  toDraft(answers: GuidedAnswers): GuidedDraft;
}

/** Un rôle de la méthode : une étape qui produit une scène. */
export interface GuidedRole {
  /** Identifiant du rôle = identifiant de l'étape (`room3`, `conclusion`…). */
  id: string;
  /** Type de scène proposé quand le MJ n'a encore rien choisi. */
  type: SceneType;
}

/** Rôles de la méthode, dans l'ordre (la structure ne dépend pas des réponses). */
export function guidedRoles(method: GuidedMethod): GuidedRole[] {
  return method.toDraft({}).scenes
    .filter(s => !!s.role)
    .map(s => ({ id: s.role as string, type: s.type }));
}

/** Valeur nettoyée d'une réponse (chaîne vide → null). */
export function answer(answers: GuidedAnswers, key: string): string | null {
  const value = answers[key]?.trim();
  return value ? value : null;
}
