import { SheetFieldProposal } from '../services/game-system.model';
import { TemplateField } from '../services/template.model';
import { addProposedFields, isAlreadyInSheet, rulesForProposal } from './sheet-proposal.util';

/**
 * Proposition d'un modèle de fiche : elle ajoute des champs et ne touche jamais à ceux
 * qui existent — les fiches déjà remplies ne perdent rien.
 */
describe('sheet-proposal.util', () => {
  const existing: TemplateField[] = [
    { name: 'Histoire', type: 'TEXT', layout: null },
    { name: 'Caractéristiques', type: 'KEY_VALUE_LIST', labels: ['FOR', 'DEX'] }
  ];

  const proposal = (name: string, type: SheetFieldProposal['type'] = 'TEXT', labels: string[] = []): SheetFieldProposal =>
    ({ name, type, labels, source: '' });

  it('reconnaît un champ déjà présent sans tenir compte de la casse ni des espaces', () => {
    expect(isAlreadyInSheet(existing, ' histoire ')).toBe(true);
    expect(isAlreadyInSheet(existing, 'Classe')).toBe(false);
    expect(isAlreadyInSheet(existing, '  ')).toBe(false);
  });

  it('ajoute les nouveaux champs à la suite, sans modifier les existants', () => {
    const result = addProposedFields(existing, [
      proposal('Classe'),
      proposal('caractéristiques', 'KEY_VALUE_LIST', ['Force', 'Agilité']),
      proposal('Points de vie', 'NUMBER'),
      proposal('Compétences', 'KEY_VALUE_LIST', ['Discrétion', 'Athlétisme']),
      proposal('classe', 'NUMBER'),
      proposal('  ')
    ]);

    expect(result.slice(0, 2)).toEqual(existing);
    expect(result.slice(2)).toEqual([
      { name: 'Classe', type: 'TEXT', layout: null },
      { name: 'Points de vie', type: 'NUMBER', layout: null },
      { name: 'Compétences', type: 'KEY_VALUE_LIST', layout: null, labels: ['Discrétion', 'Athlétisme'] }
    ]);
    expect(existing).toHaveLength(2);
    expect(existing[1].labels).toEqual(['FOR', 'DEX']);
  });

  it('envoie les règles de la version affichée, sinon celles de l\'autre version', () => {
    const fr = [{ title: ' Combat ', content: ' Initiative. ' }, { title: 'Vide', content: '  ' }, { title: '', content: 'x' }];
    const en = [{ title: 'Combat', content: 'Initiative.' }, { title: 'Magic', content: 'Spells.' }];

    expect(rulesForProposal(fr, en)).toEqual([{ title: 'Combat', content: 'Initiative.' }]);
    expect(rulesForProposal([{ title: 'Vide', content: '' }], en)).toEqual(en);
    expect(rulesForProposal([], [])).toEqual([]);
  });
});
