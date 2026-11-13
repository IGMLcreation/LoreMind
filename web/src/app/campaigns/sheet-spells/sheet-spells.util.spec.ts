import { Spell } from '../../services/spell.model';
import { addableSpells, knownSpells, sameIds } from './sheet-spells.util';

const spell = (id: string | null, name: string, extra: Partial<Spell> = {}): Spell =>
  ({ id, name, values: {}, ...extra });

const CATALOGUE = [
  spell('1', 'Éclair de givre', { level: 'Rang 1', school: 'Tempête' }),
  spell('2', 'Voile de brume', { level: 'Rang 1', school: 'Voile' }),
  spell('3', 'Tempête de cendres', { level: 'Rang 3', school: 'Tempête' }),
  spell(null, 'Pas encore enregistré')
];

describe('sheet-spells.util', () => {
  it('retrouve les sorts connus dans l\'ordre choisi, sans ceux qui ont quitté le catalogue', () => {
    expect(knownSpells(CATALOGUE, ['3', '99', '1']).map(s => s.name)).toEqual(['Tempête de cendres', 'Éclair de givre']);
    expect(knownSpells(CATALOGUE, [])).toEqual([]);
    expect(knownSpells([], ['1'])).toEqual([]);
  });

  it('propose à l\'ajout les sorts pas encore connus, cherchés par nom, niveau ou école', () => {
    const names = (ids: string[], query: string) => addableSpells(CATALOGUE, ids, query).map(s => s.name);

    expect(names([], '')).toEqual(['Éclair de givre', 'Voile de brume', 'Tempête de cendres']);
    expect(names(['2'], '')).toEqual(['Éclair de givre', 'Tempête de cendres']);
    expect(names([], '  TEMPÊTE ')).toEqual(['Éclair de givre', 'Tempête de cendres']);
    expect(names([], 'rang 3')).toEqual(['Tempête de cendres']);
    expect(names(['1', '2', '3'], '')).toEqual([]);
    expect(names([], 'zzz')).toEqual([]);
  });

  it('compare deux listes de sorts connus, ordre compris', () => {
    expect(sameIds(['1', '2'], ['1', '2'])).toBe(true);
    expect(sameIds(['1', '2'], ['2', '1'])).toBe(false);
    expect(sameIds(['1'], ['1', '2'])).toBe(false);
    expect(sameIds([], [])).toBe(true);
  });
});
