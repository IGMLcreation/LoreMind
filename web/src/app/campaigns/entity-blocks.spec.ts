import { readFileSync, readdirSync } from 'node:fs';
import { join } from 'node:path';

import {
  ARC_BLOCKS, ARC_BLOCK_LABELS, BlockState, CHAPTER_BLOCKS, CHAPTER_BLOCK_LABELS, QUEST_BLOCKS,
  QUEST_BLOCK_LABELS, addableOf, choicesOf, filledOf, visibleOf
} from './entity-blocks';
import { SCENE_BLOCKS, SCENE_BLOCK_LABELS } from './scene/scene-blocks';

/**
 * Fiches en « noyau + rubriques » : ce qui s'affiche, ce qui reste proposable, et la règle
 * d'or pour les campagnes déjà écrites — rien de rempli n'est jamais caché.
 */
const FRAGMENTS_DIR = join(process.cwd(), 'src/assets/i18n/fragments');

function i18n(lang: 'fr' | 'en'): Record<string, Record<string, unknown>> {
  const all: Record<string, Record<string, unknown>> = {};
  for (const file of readdirSync(FRAGMENTS_DIR).filter(f => f.endsWith(`.${lang}.json`))) {
    Object.assign(all, JSON.parse(readFileSync(join(FRAGMENTS_DIR, file), 'utf-8')));
  }
  return all;
}

describe('entity blocks', () => {
  const all = ['a', 'b', 'c', 'd'] as const;

  it('shows the default, shown and filled blocks, in display order', () => {
    expect(visibleOf(all, ['c'], ['a'], ['d'])).toEqual(['a', 'c', 'd']);
    expect(visibleOf(all, [], [], [])).toEqual([]);
  });

  it('never hides a filled block', () => {
    for (const block of all) {
      expect(visibleOf(all, [], [], [block])).toContain(block);
    }
  });

  it('shows the block a link points to', () => {
    expect(visibleOf(all, [], [], [], 'b')).toEqual(['b']);
    expect(visibleOf(all, [], [], [], null)).toEqual([]);
  });

  it('offers what is neither visible nor irrelevant on this sheet', () => {
    expect(addableOf(all, ['a'], ['d'])).toEqual(['b', 'c']);
    expect(addableOf(all, all)).toEqual([]);
  });

  it('lists the filled blocks and turns blocks into labelled choices', () => {
    expect(filledOf({ a: true, b: false, c: true })).toEqual(['a', 'c']);
    expect(choicesOf(['a'], { a: 'x.title' })).toEqual([{ id: 'a', labelKey: 'x.title' }]);
  });
});

describe('block state', () => {
  it('keeps a block that had content when the sheet opened, even once emptied', () => {
    const state = new BlockState<'notes' | 'icon'>();
    state.reset(['notes']);
    expect(visibleOf(['notes', 'icon'], [], state.shownBlocks, [])).toEqual(['notes']);
    expect(state.isAdded('notes')).toBe(false);
  });

  it('shows and opens a block the author asked for', () => {
    const state = new BlockState<'notes' | 'icon'>();
    state.reset([]);
    state.add('icon');
    expect(state.shownBlocks).toEqual(['icon']);
    expect(state.isAdded('icon')).toBe(true);
  });

  it('forgets everything when another sheet is opened', () => {
    const state = new BlockState<'notes' | 'icon'>();
    state.add('icon');
    state.reset(['notes']);
    expect(state.shownBlocks).toEqual(['notes']);
    expect(state.isAdded('icon')).toBe(false);
  });
});

describe('block labels', () => {
  const sheets: [string, readonly string[], Record<string, string>][] = [
    ['arc', ARC_BLOCKS, ARC_BLOCK_LABELS],
    ['chapter', CHAPTER_BLOCKS, CHAPTER_BLOCK_LABELS],
    ['quest', QUEST_BLOCKS, QUEST_BLOCK_LABELS],
    ['scene', SCENE_BLOCKS, SCENE_BLOCK_LABELS]
  ];

  for (const lang of ['fr', 'en'] as const) {
    it.each(sheets)(`${lang}: every %s block has a title`, (_sheet, blocks, labels) => {
      const texts = i18n(lang);
      for (const block of blocks) {
        const [ns, key] = labels[block].split('.');
        const value = texts[ns]?.[key];
        expect(typeof value === 'string' && value.trim().length > 0, `${labels[block]} (${lang})`).toBe(true);
      }
    });

    it(`${lang}: the adder has its texts`, () => {
      const texts = i18n(lang)['entityBlocks'];
      expect(typeof texts?.['title']).toBe('string');
      expect(typeof texts?.['hint']).toBe('string');
    });
  }
});
