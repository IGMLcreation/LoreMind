import { describe, expect, it } from 'vitest';
import { importOutcomeNotes } from './campaign-import-notes.util';
import { CampaignImportOutcome } from '../../../services/campaign-import.model';

const outcome = (over: Partial<CampaignImportOutcome> = {}): CampaignImportOutcome => ({
  splitMethod: 'bookmarks', sourceLanguage: 'fr', untranslated: 0, skippedAids: 0, aiInterrupted: false, ...over,
});

describe('importOutcomeNotes', () => {
  it("ne dit rien quand l'IA a fait le découpage (pas de compte rendu)", () => {
    expect(importOutcomeNotes(null)).toEqual([]);
    expect(importOutcomeNotes(undefined)).toEqual([]);
  });

  it("dit d'où vient le découpage", () => {
    expect(importOutcomeNotes(outcome())).toEqual([{ key: 'campaignImport.noteSplitBookmarks' }]);
    expect(importOutcomeNotes(outcome({ splitMethod: 'headings' })))
      .toEqual([{ key: 'campaignImport.noteSplitHeadings' }]);
    expect(importOutcomeNotes(outcome({ splitMethod: 'autre' }))).toEqual([]);
  });

  it('signale les aides manquantes et la traduction incomplète', () => {
    expect(importOutcomeNotes(outcome({ skippedAids: 2, untranslated: 5 })).slice(1)).toEqual([
      { key: 'campaignImport.noteSkippedAids', params: { n: 2 } },
      { key: 'campaignImport.noteUntranslated', params: { n: 5 } },
    ]);
  });

  it('une IA interrompue se dit en une seule note', () => {
    expect(importOutcomeNotes(outcome({ aiInterrupted: true, splitMethod: null, untranslated: 3 })))
      .toEqual([{ key: 'campaignImport.noteAiInterrupted' }]);
  });
});
