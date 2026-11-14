import { describe, it, expect } from 'vitest';
import {
  cantripLabel, compareLevels, harmonizeSpells, isCantrip, normalizeLevel, tidySchool
} from './spell-harmonize.util';
import { Spell } from '../services/spell.model';

const FR = cantripLabel('fr');
const spell = (name: string, level: string, school = ''): Spell => ({ name, level, school, description: '', values: {} });

describe('normalizeLevel', () => {
  it('écrit un niveau numéroté par son seul nombre', () => {
    for (const raw of ['1', 'Niveau 1', 'NIVEAU 1', 'niveau  1', 'Niv. 1', 'Level 1', 'Sort de niveau 1',
      '1er niveau', '1st level', '01']) {
      expect(normalizeLevel(raw, FR), raw).toBe('1');
    }
    expect(normalizeLevel('3e niveau', FR)).toBe('3');
    expect(normalizeLevel('Niveau 10', FR)).toBe('10');
  });

  it('laisse de côté ce qui suit le niveau', () => {
    expect(normalizeLevel('NIVEAU 3, ZONE', FR)).toBe('3');
    expect(normalizeLevel('Niveau 9, Zone', FR)).toBe('9');
    expect(normalizeLevel('5 (zone)', FR)).toBe('5');
  });

  it('donne un seul nom aux sorts de niveau 0', () => {
    for (const raw of ['Tour de magie', 'TOUR DE MAGIE', 'Tours de magie', 'Tour', 'TOUR', 'Cantrip', 'cantrips',
      'Sort mineur']) {
      expect(normalizeLevel(raw, FR), raw).toBe('Tour de magie');
    }
    expect(normalizeLevel('Tour de magie', cantripLabel('en'))).toBe('Cantrip');
    expect(cantripLabel('de')).toBe('Tour de magie');
  });

  it('garde la précision qui suit', () => {
    expect(normalizeLevel('CANTRIP UTILITAIRE', FR)).toBe('Tour de magie utilitaire');
    expect(normalizeLevel('Cantrip utilitaire', FR)).toBe('Tour de magie utilitaire');
  });

  it("ne prend pas pour un niveau 0 un mot qui commence pareil", () => {
    expect(normalizeLevel('Tourmente', FR)).toBe('Tourmente');
    expect(isCantrip('Tourmente')).toBe(false);
    expect(isCantrip('  tour ')).toBe(true);
  });

  it("garde le vocabulaire d'un autre système, casse rangée", () => {
    expect(normalizeLevel('Rang II', FR)).toBe('Rang II');
    expect(normalizeLevel('RANG II', FR)).toBe('Rang II');
    expect(normalizeLevel('Cercle 3', FR)).toBe('Cercle 3');
    // Livre en anglais : « TIER 3, AOE » et « Tier 3 » sont le même palier.
    expect(normalizeLevel('TIER 3, AOE', FR)).toBe('Tier 3');
    expect(normalizeLevel('Tier 3', FR)).toBe('Tier 3');
    expect(normalizeLevel('tier 1', FR)).toBe('Tier 1');
    expect(normalizeLevel('RANG 2', FR)).toBe('Rang 2');
    expect(normalizeLevel('RITUEL MAJEUR', FR)).toBe('Rituel majeur');
    expect(normalizeLevel('1-3', FR)).toBe('1-3');
    expect(normalizeLevel('1/2', FR)).toBe('1/2');
    expect(normalizeLevel('  ', FR)).toBe('');
    expect(normalizeLevel(null, FR)).toBe('');
  });
});

describe('tidySchool', () => {
  it("retire l'habillage d'une école", () => {
    expect(tidySchool('Sorts de foudre')).toBe('Foudre');
    expect(tidySchool('Sorts radiants')).toBe('Radiants');
    expect(tidySchool("École d'évocation")).toBe('Évocation');
    expect(tidySchool('Magie du feu')).toBe('Feu');
    expect(tidySchool('Fire spells')).toBe('Fire');
    expect(tidySchool('School of Necromancy')).toBe('Necromancy');
    expect(tidySchool('NÉCROTIQUE')).toBe('Nécrotique');
  });

  it("ne vide pas une école et ne coupe pas un nom qui se tient seul", () => {
    expect(tidySchool('Magie blanche')).toBe('Magie blanche');
    expect(tidySchool('Sorts')).toBe('Sorts');
    expect(tidySchool('vent')).toBe('Vent');
    expect(tidySchool('')).toBe('');
  });
});

describe('harmonizeSpells', () => {
  it('rassemble les écritures relevées sur un vrai catalogue', () => {
    const spells = [
      spell('Arc Lightning', '1', 'Sorts de foudre'),
      spell('Heal', 'NIVEAU 1', 'Sorts radiants'),
      spell('Vampiric Greed', 'NIVEAU 3, ZONE', 'Sorts nécrotiques'),
      spell('Beautify', 'Cantrip', 'Radiant'),
      spell('False Face', 'Cantrip', 'Nécrotique'),
      spell('Fire Step', 'CANTRIP UTILITAIRE', 'Feu'),
      spell('Spark Buddy', 'CANTRIP UTILITAIRE', 'Foudre'),
      spell('Razor Wind', 'Tour', 'Sorts de vent'),
      spell('Rebuke', 'TOUR', 'Sorts radiants'),
      spell('Flame Dart', 'Tour de magie', 'Sorts de feu'),
      spell('Withering Touch', 'TOUR DE MAGIE', 'Sorts nécrotiques')
    ];
    const { spells: out, changed } = harmonizeSpells(spells, FR);
    expect(out.map(s => s.level)).toEqual(['1', '1', '3', 'Tour de magie', 'Tour de magie',
      'Tour de magie utilitaire', 'Tour de magie utilitaire', 'Tour de magie', 'Tour de magie',
      'Tour de magie', 'Tour de magie']);
    expect(out.map(s => s.school)).toEqual(['Foudre', 'Radiant', 'Nécrotique', 'Radiant', 'Nécrotique',
      'Feu', 'Foudre', 'Vent', 'Radiant', 'Feu', 'Nécrotique']);
    expect(changed).toBe(11);
    // Rien d'autre ne bouge, et l'entrée n'est pas modifiée.
    expect(out.map(s => s.name)).toEqual(spells.map(s => s.name));
    expect(spells[1].level).toBe('NIVEAU 1');
  });

  it('rend le même objet pour un sort déjà harmonisé', () => {
    const tidy = spell('Zap', 'Tour de magie', 'Foudre');
    const { spells: out, changed } = harmonizeSpells([tidy, spell('Heal', '1')], FR);
    expect(changed).toBe(0);
    expect(out[0]).toBe(tidy);
    // Une seconde passe ne change plus rien.
    const once = harmonizeSpells([spell('A', 'NIVEAU 2', 'Sorts de glace')], FR).spells;
    expect(harmonizeSpells(once, FR).changed).toBe(0);
  });

  it("aligne une proposition sur l'écriture du catalogue, sans toucher au catalogue", () => {
    const catalogue = [spell('Zap', 'Tour de magie', 'Évocation'), spell('Bolt', '1', 'Évocation')];
    const { spells: out } = harmonizeSpells([spell('Spark', 'cantrip', 'evocations')], FR, catalogue);
    expect(out[0]).toMatchObject({ level: 'Tour de magie', school: 'Évocation' });
    expect(catalogue[0].school).toBe('Évocation');
  });

  it('retient l’écriture la plus fréquente, sinon la plus courte', () => {
    const out = harmonizeSpells([spell('A', 'Rituel'), spell('B', 'rituel'), spell('C', 'rituel'),
      spell('D', '', 'Ombres'), spell('E', '', 'Ombre')], FR).spells;
    expect(out.map(s => s.level)).toEqual(['rituel', 'rituel', 'rituel', '', '']);
    expect(out.slice(3).map(s => s.school)).toEqual(['Ombre', 'Ombre']);
  });
});

describe('compareLevels', () => {
  it('range les tours de magie avant le niveau 1, puis les nombres dans l’ordre', () => {
    const levels = ['10', 'Rang II', '2', 'Tour de magie utilitaire', '1', 'Tour de magie'];
    expect(levels.sort(compareLevels)).toEqual(
      ['Tour de magie', 'Tour de magie utilitaire', '1', '2', '10', 'Rang II']);
  });
});
