import { describe, expect, it } from 'vitest';
import { IMAGE_PLACEMENTS, placementOf, prunePlacements, withPlacement } from './image-placement';

describe('placement des illustrations', () => {
  it('propose les six placements du core, automatique en premier', () => {
    expect(IMAGE_PLACEMENTS).toEqual(['AUTO', 'IN_TEXT', 'BANNER', 'FULL_PAGE', 'FADE_TOP', 'FADE_BOTTOM']);
  });

  it('une image sans choix est en automatique', () => {
    expect(placementOf(undefined, '7')).toBe('AUTO');
    expect(placementOf(null, '7')).toBe('AUTO');
    expect(placementOf({ '8': 'BANNER' }, '7')).toBe('AUTO');
    expect(placementOf({ '7': 'FADE_BOTTOM' }, '7')).toBe('FADE_BOTTOM');
  });

  it('choisir un placement ne modifie pas la carte d\'origine', () => {
    const before = { '7': 'BANNER' } as const;
    const after = withPlacement(before, '8', 'FULL_PAGE');
    expect(after).toEqual({ '7': 'BANNER', '8': 'FULL_PAGE' });
    expect(before).toEqual({ '7': 'BANNER' });
    expect(withPlacement(undefined, '7', 'IN_TEXT')).toEqual({ '7': 'IN_TEXT' });
  });

  it('revenir en automatique retire l\'entrée', () => {
    expect(withPlacement({ '7': 'BANNER', '8': 'FADE_TOP' }, '7', 'AUTO')).toEqual({ '8': 'FADE_TOP' });
    expect(withPlacement({}, '7', 'AUTO')).toEqual({});
  });

  it('une image retirée de la galerie perd son placement', () => {
    expect(prunePlacements({ '7': 'BANNER', '8': 'FADE_TOP' }, ['8', '9'])).toEqual({ '8': 'FADE_TOP' });
    expect(prunePlacements(undefined, ['8'])).toEqual({});
    expect(prunePlacements({ '8': 'AUTO' }, ['8'])).toEqual({});
  });
});
