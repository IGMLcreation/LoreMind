import { describe, it, expect } from 'vitest';
import { importTranslation, MAX_UNTRANSLATED_SHOWN } from './rules-import.util';

const LANGS = ['fr', 'en'] as const;
const EN = { Combat: 'd20 roll', Magic: 'spells' };

describe('importTranslation', () => {
  it("ne dit rien d'un import dans une seule langue (langue du livre inconnue)", () => {
    expect(importTranslation(undefined, null, [], LANGS)).toEqual({ kind: 'none' });
    expect(importTranslation({ en: EN }, null, [], LANGS)).toEqual({ kind: 'none' });
    expect(importTranslation({ de: EN }, 'de', [], LANGS)).toEqual({ kind: 'none' });
  });

  it('annonce une traduction complète', () => {
    const fr = { Combat: 'jet de d20', Magie: 'sorts' };
    expect(importTranslation({ en: EN, fr }, 'en', [], LANGS))
      .toEqual({ kind: 'translated', source: 'en', targets: ['fr'] });
  });

  it("signale une traduction qui n'a pas abouti : seul l'onglet du livre est rempli", () => {
    expect(importTranslation({ en: EN }, 'en', [], LANGS))
      .toEqual({ kind: 'failed', source: 'en', targets: ['fr'] });
    expect(importTranslation({ en: EN, fr: {} }, 'en', [], LANGS).kind).toBe('failed');
  });

  it('compte et cite les sections restées dans la langue du livre', () => {
    const fr = { Combat: 'jet de d20', Magic: 'spells' };
    expect(importTranslation({ en: EN, fr }, 'en', ['Magic'], LANGS))
      .toEqual({ kind: 'partial', source: 'en', targets: ['fr'], count: 1, total: 2, titles: 'Magic' });
  });

  it('abrège une longue liste de sections non traduites', () => {
    const titles = Array.from({ length: MAX_UNTRANSLATED_SHOWN + 3 }, (_, i) => `S${i}`);
    const all = Object.fromEntries(titles.map(t => [t, 'text']));
    const outcome = importTranslation({ en: all, fr: all }, 'en', titles, LANGS);
    expect(outcome).toMatchObject({ kind: 'partial', count: 8, total: 8, titles: 'S0, S1, S2, S3, S4…' });
  });
});
