import { SCENE_BLOCKS, addableBlocks, defaultBlocks, visibleBlocks } from './scene-blocks';

/**
 * Éditeur de scène en « noyau + rubriques » : ce qui s'affiche selon le type, ce qui est
 * déjà rempli, et ce que l'auteur a demandé. Règle d'or : rien de rempli n'est caché.
 */
describe('scene blocks', () => {
  it('proposes the blocks the scene type calls for', () => {
    expect(defaultBlocks('ENCOUNTER')).toEqual(['combat', 'battlemap']);
    expect(defaultBlocks('LOCATION')).toEqual(['context', 'rooms']);
    expect(defaultBlocks('EVENT')).toEqual([]);
    expect(defaultBlocks(null)).toEqual(['context']);
  });

  it('shows a block as soon as it has content, whatever the type', () => {
    expect(visibleBlocks('EVENT', [], ['combat', 'illustrations'])).toEqual(['combat', 'illustrations']);
  });

  it('keeps a block shown during this edit even once emptied', () => {
    expect(visibleBlocks('EVENT', ['purpose'], [])).toEqual(['purpose']);
  });

  it('lists the blocks in display order, without duplicates', () => {
    expect(visibleBlocks('LOCATION', ['icon', 'context'], ['rooms', 'combat']))
      .toEqual(['context', 'combat', 'rooms', 'icon']);
  });

  it('opens the block a review link points to, and ignores a core section', () => {
    expect(visibleBlocks('EVENT', [], [], 'combat')).toEqual(['combat']);
    expect(visibleBlocks('EVENT', [], [], 'rooms')).toEqual(['rooms']);
    expect(visibleBlocks('EVENT', [], [], 'narration')).toEqual([]);
  });

  it('drops the type blocks that stayed empty when the type changes', () => {
    expect(visibleBlocks('ENCOUNTER', [], [])).toEqual(['combat', 'battlemap']);
    expect(visibleBlocks('REVELATION', [], [])).toEqual([]);
  });

  it('offers every hidden block, the lore pages only when the campaign has a lore', () => {
    const visible = visibleBlocks('ENCOUNTER', [], []);
    expect(addableBlocks(visible, true)).toEqual(['context', 'rooms', 'illustrations', 'lore', 'purpose', 'icon']);
    expect(addableBlocks(visible, false)).toEqual(['context', 'rooms', 'illustrations', 'purpose', 'icon']);
    expect(addableBlocks(SCENE_BLOCKS, true)).toEqual([]);
  });
});
