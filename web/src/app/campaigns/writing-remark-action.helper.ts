import { WritingRemark } from '../services/writing-review.model';
import { GapAction } from './gap-action.helper';

/**
 * Lien « Voir » d'une remarque de relecture : ouvre l'éditeur concerné avec la
 * section en cause dépliée (`?focus=…`), comme le « Corriger » du readiness.
 */
export function remarkAction(remark: WritingRemark, campaignId: string): GapAction {
  const base = ['/campaigns', campaignId];
  const focus = FOCUS_BY_RULE[remark.ruleId];
  const queryParams = focus ? { focus } : undefined;
  switch (remark.entityType) {
    case 'SCENE':
      return {
        link: [...base, 'arcs', remark.arcId ?? '', 'chapters', remark.chapterId ?? '', 'scenes', remark.entityId, 'edit'],
        queryParams
      };
    case 'CHAPTER':
      // Couloir / rythme : c'est l'enchaînement des scènes qu'il faut voir (vue du chapitre).
      if (!focus) return { link: [...base, 'arcs', remark.arcId ?? '', 'chapters', remark.entityId] };
      return { link: [...base, 'arcs', remark.arcId ?? '', 'chapters', remark.entityId, 'edit'], queryParams };
    case 'ARC':
      return { link: [...base, 'arcs', remark.entityId, 'edit'], queryParams };
    case 'NPC':
      return { link: [...base, 'npcs', remark.entityId, 'edit'] };
    default:
      return { link: base };
  }
}

/** Méthode guidée qui répond à une remarque : son identifiant et où l'ouvrir. */
export interface RemarkMethodHint {
  methodId: string;
  action: GapAction;
}

/**
 * Pont de la relecture vers les méthodes guidées : certaines remarques décrivent exactement
 * le problème qu'une méthode résout. Dans un chapitre, le lien ouvre sa vue avec la méthode
 * proposée (elle se pose sur les scènes déjà écrites) ; sinon il ouvre l'assistant.
 * Le Core signale un chapitre qui suit déjà une méthode par le paramètre `guidedMethod`.
 */
export function remarkMethodHint(remark: WritingRemark, campaignId: string): RemarkMethodHint | null {
  const methodId = METHOD_BY_RULE[remark.ruleId];
  // Chapitre qui suit déjà une méthode : on ne lui en conseille pas une autre.
  if (!methodId || remark.params?.['guidedMethod']) return null;
  const base = ['/campaigns', campaignId];
  if (remark.arcId && remark.chapterId) {
    return {
      methodId,
      action: { link: [...base, 'arcs', remark.arcId, 'chapters', remark.chapterId], queryParams: { method: methodId } }
    };
  }
  return { methodId, action: { link: [...base, 'guided', methodId] } };
}

/** Méthode guidée conseillée selon la règle (clé = ruleId complet). */
const METHOD_BY_RULE: Record<string, string> = {
  'WRITE-003-SINGLE-CLUE': 'investigation',
  'WRITE-012-CHOKEPOINT': 'investigation',
  'WRITE-014-NO-PROACTIVE': 'investigation',
  'WRITE-015-SAME-SOURCE-CLUES': 'investigation',
  'WRITE-016-NPC-NO-MOTIVATION': 'villain-plan'
};

/** Section de l'éditeur à déplier selon la règle (clé = ruleId complet). */
const FOCUS_BY_RULE: Record<string, string> = {
  'WRITE-002-FAKE-CHOICE': 'branches',
  'WRITE-003-SINGLE-CLUE': 'branches',
  'WRITE-005-NO-STAKES': 'stakes',
  'WRITE-006-LONG-NARRATION': 'narration',
  'WRITE-007-NARRATION-DECIDES': 'narration',
  'WRITE-008-COMBAT-NO-PURPOSE': 'combat',
  'WRITE-009-SINGLE-ENDING': 'choices',
  'WRITE-011-ISOLATED-SCENE': 'branches',
  'WRITE-012-CHOKEPOINT': 'choices',
  'WRITE-013-LINEAR-DUNGEON': 'rooms',
  'WRITE-015-SAME-SOURCE-CLUES': 'branches',
  'WRITE-017-SINGLE-HOOK': 'hooks',
  'WRITE-019-TRIAL-IS-COMBAT': 'combat',
  'WRITE-020-CONCLUSION-FEW-CLUES': 'branches'
};
