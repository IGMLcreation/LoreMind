import { CampaignImportOutcome } from '../../../services/campaign-import.model';

/** Une note à afficher au-dessus de l'arbre : clé de traduction et ses paramètres. */
export interface ImportNote {
  key: string;
  params?: Record<string, number>;
}

const SPLIT_NOTES: Record<string, string> = {
  bookmarks: 'campaignImport.noteSplitBookmarks',
  headings: 'campaignImport.noteSplitHeadings',
};

/**
 * Ce qu'il faut dire à l'utilisateur sur l'import qu'il s'apprête à réviser : d'où vient le
 * découpage (et que le texte est celui du livre), puis ce que l'IA n'a pas pu faire.
 * Aucune note quand l'IA a reconstruit elle-même l'arborescence (pas de compte rendu).
 */
export function importOutcomeNotes(outcome: CampaignImportOutcome | null | undefined): ImportNote[] {
  if (!outcome) return [];
  const notes: ImportNote[] = [];
  const split = SPLIT_NOTES[outcome.splitMethod ?? ''];
  if (split) notes.push({ key: split });
  if (outcome.aiInterrupted) {
    // Rien d'autre à détailler : ni aides ni traduction n'ont été gardées.
    notes.push({ key: 'campaignImport.noteAiInterrupted' });
    return notes;
  }
  if (outcome.skippedAids > 0) {
    notes.push({ key: 'campaignImport.noteSkippedAids', params: { n: outcome.skippedAids } });
  }
  if (outcome.untranslated > 0) {
    notes.push({ key: 'campaignImport.noteUntranslated', params: { n: outcome.untranslated } });
  }
  return notes;
}
