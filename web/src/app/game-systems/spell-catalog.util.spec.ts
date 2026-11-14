import { Spell } from '../services/spell.model';
import { TemplateField } from '../services/template.model';
import {
  NO_FILTER, distinctValues, filterSpells, firstUnnamedSpell, hasInvalidField, isEmptySpell, isFiltering,
  newSpell, sortByLevelThenName, summary, toDraft, toPayload, usableFields
} from './spell-catalog.util';

const spell = (name: string, extra: Partial<Spell> = {}): Spell => ({ name, values: {}, ...extra });
const field = (name: string): TemplateField => ({ name, type: 'TEXT' } as TemplateField);

describe('spell-catalog.util', () => {
  it('un sort ajouté puis laissé vide n\'est ni enregistré ni bloquant', () => {
    const empty = newSpell();
    expect(isEmptySpell(empty)).toBe(true);
    expect(isEmptySpell(spell('', { values: { Portée: '  ' } }))).toBe(true);
    expect(isEmptySpell(spell('', { values: { Portée: '12 m' } }))).toBe(false);
    expect(firstUnnamedSpell([empty, spell('Éclair')])).toBeNull();
  });

  it('un sort rempli mais sans nom bloque l\'enregistrement', () => {
    const unnamed = spell('  ', { description: 'Un trait de brume.' });
    expect(firstUnnamedSpell([spell('Éclair'), unnamed])).toBe(unnamed);
  });

  it('prépare l\'envoi : sorts vides retirés, textes nettoyés, valeurs vides retirées', () => {
    const payload = toPayload([
      { id: '7', name: '  Éclair ', level: ' 1 ', school: '', description: '  Un trait.  ', values: { Portée: ' 12 m ', Durée: ' ' } },
      newSpell(),
      spell('Voile')
    ]);

    expect(payload).toEqual([
      { id: '7', name: 'Éclair', level: '1', school: null, description: 'Un trait.', values: { Portée: '12 m' } },
      { id: null, name: 'Voile', level: null, school: null, description: null, values: {} }
    ]);
  });

  it('charge un sort replié, sans partager ses valeurs avec la réponse du serveur', () => {
    const source: Spell = { id: '3', name: 'Voile', level: null, values: { Portée: 'soi' } };
    const draft = toDraft(source);

    draft.values['Portée'] = 'contact';
    expect(draft.collapsed).toBe(true);
    expect(draft.level).toBe('');
    expect(source.values['Portée']).toBe('soi');
  });

  it('cherche dans le nom, la description et les valeurs, et filtre par niveau et par école', () => {
    const spells = [
      spell('Éclair de brume', { level: '1', school: 'Évocation', description: 'Un trait glacé.' }),
      spell('Voile', { level: '1', school: 'Illusion', values: { Portée: 'Brume proche' } }),
      spell('Tempête', { level: '3', school: 'Évocation' })
    ];
    const names = (filter: Partial<typeof NO_FILTER>) =>
      filterSpells(spells, { ...NO_FILTER, ...filter }).map(s => s.name);

    expect(names({})).toEqual(['Éclair de brume', 'Voile', 'Tempête']);
    expect(names({ text: 'BRUME' })).toEqual(['Éclair de brume', 'Voile']);
    expect(names({ text: 'glacé' })).toEqual(['Éclair de brume']);
    expect(names({ level: '1', school: 'Évocation' })).toEqual(['Éclair de brume']);
    expect(names({ school: 'Évocation', text: 'temp' })).toEqual(['Tempête']);
    expect(isFiltering(NO_FILTER)).toBe(false);
    expect(isFiltering({ ...NO_FILTER, text: '  ' })).toBe(false);
    expect(isFiltering({ ...NO_FILTER, level: '1' })).toBe(true);
  });

  it('liste les niveaux et les écoles présents, dans l\'ordre naturel', () => {
    const spells = [spell('A', { level: '10' }), spell('B', { level: ' 2 ' }), spell('C', { level: '2', school: 'Illusion' }),
      spell('D', { school: 'Abjuration' }), spell('E', { level: 'Tour de magie' })];

    // Les tours de magie passent avant le niveau 1.
    expect(distinctValues(spells, 'level')).toEqual(['Tour de magie', '2', '10']);
    expect(distinctValues(spells, 'school')).toEqual(['Abjuration', 'Illusion']);
  });

  it('range par niveau puis par nom, les sorts sans niveau à la fin, sans modifier la liste reçue', () => {
    const spells = [spell('Voile', { level: '2' }), spell('Sans niveau'), spell('Tempête', { level: '10' }),
      spell('éclair', { level: '2' }), spell('Bouclier', { level: '1' })];

    expect(sortByLevelThenName(spells).map(s => s.name))
      .toEqual(['Bouclier', 'éclair', 'Voile', 'Tempête', 'Sans niveau']);
    expect(spells[0].name).toBe('Voile');
  });

  it('résume la description sur une ligne', () => {
    expect(summary(spell('A', { description: '  Un trait\n de brume.  ' }))).toBe('Un trait de brume.');
    expect(summary(spell('A', { description: 'x'.repeat(200) }), 10)).toBe('xxxxxxxxxx…');
    expect(summary(spell('A'))).toBe('');
  });

  it('ne garde du modèle que les champs nommés, et signale un champ sans nom ou en double', () => {
    expect(usableFields([field('Portée'), field('  ')]).map(f => f.name)).toEqual(['Portée']);
    expect(hasInvalidField([field('Portée'), field('Durée')])).toBe(false);
    expect(hasInvalidField([field('Portée'), field('portée ')])).toBe(true);
    expect(hasInvalidField([field('')])).toBe(true);
    expect(hasInvalidField([])).toBe(false);
  });
});
