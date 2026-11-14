import { ProposedSpell } from '../services/spell.model';
import { SpellDraft } from './spell-catalog.util';
import {
  addProposedSpells, chunksFor, isInCatalogue, looksLikeMagic, splitText, suggestedSections
} from './spell-proposal.util';

const draft = (name: string, extra: Partial<SpellDraft> = {}): SpellDraft =>
  ({ name, level: '', school: '', description: '', values: {}, collapsed: true, ...extra });
const proposed = (name: string, extra: Partial<ProposedSpell> = {}): ProposedSpell =>
  ({ name, level: '', school: '', description: 'Un effet.', values: {}, excerpt: 'Un passage des règles.', ...extra });

describe('spell-proposal.util', () => {
  it('reconnaît les sections qui parlent de magie, en français et en anglais', () => {
    expect(looksLikeMagic('Magie et sorts')).toBe(true);
    expect(looksLikeMagic('SPELLS')).toBe(true);
    expect(looksLikeMagic('Prières et miracles')).toBe(true);
    expect(looksLikeMagic('Combat')).toBe(false);
    // Un parchemin ou une baguette permet de lancer un sort, mais n'en est pas un.
    expect(looksLikeMagic('Équipement › Parchemins de sorts et Baguettes')).toBe(false);
    expect(looksLikeMagic('Equipment › Spell Scrolls & Wands')).toBe(false);
    expect(looksLikeMagic('Equipment › Magical Items')).toBe(false);
    expect(looksLikeMagic('Magie › Sorts radiants')).toBe(true);
    expect(suggestedSections([{ title: 'Combat', content: 'x' }, { title: 'Cast Spell', content: 'x' },
      { title: 'Mage', content: 'x' }])).toEqual(['Cast Spell', 'Mage']);
    expect(suggestedSections([{ title: 'Combat', content: 'x' }])).toEqual([]);
  });

  it('laisse entier un texte qui tient dans un morceau', () => {
    expect(splitText('  Un texte court.  ', 100)).toEqual(['Un texte court.']);
    expect(splitText('   ', 100)).toEqual([]);
  });

  it('coupe avant un titre plutôt qu\'au milieu d\'un sort', () => {
    const spell = (name: string) => `### ${name}\n${'x'.repeat(30)}\n\n${'y'.repeat(30)}`;
    const text = ['Préambule de la section.', spell('Éclair'), spell('Voile'), spell('Tempête')].join('\n\n');

    const chunks = splitText(text, 150);

    expect(chunks.every(c => c.length <= 150)).toBe(true);
    // Chaque sort reste entier dans son morceau : titre, premier et second paragraphe ensemble.
    for (const name of ['Éclair', 'Voile', 'Tempête']) {
      const holder = chunks.filter(c => c.includes(`### ${name}`));
      expect(holder).toHaveLength(1);
      expect(holder[0]).toContain(`### ${name}\n${'x'.repeat(30)}\n\n${'y'.repeat(30)}`);
    }
    expect(chunks.join('\n\n')).toBe(text);
  });

  it('recoupe aux lignes vides, puis net, un bloc trop long pour un morceau', () => {
    const chunks = splitText(`### Long\n${'a'.repeat(40)}\n\n${'b'.repeat(40)}\n\n${'c'.repeat(130)}`, 60);

    expect(chunks.every(c => c.length <= 60)).toBe(true);
    expect(chunks[0]).toBe(`### Long\n${'a'.repeat(40)}`);
    expect(chunks[1]).toBe('b'.repeat(40));
    expect(chunks.slice(2).join('')).toBe('c'.repeat(130));
  });

  it('prépare les morceaux des sections cochées, dans l\'ordre du livre, avec leur rang', () => {
    const rules = [
      { title: 'Combat', content: 'Jamais lu.' },
      { title: 'Magie', content: `### A\n${'x'.repeat(50)}\n\n### B\n${'y'.repeat(50)}` },
      { title: 'Prières', content: 'Une prière courte.' },
      { title: 'Vide', content: '  ' }
    ];

    const chunks = chunksFor(rules, new Set(['Prières', 'Magie', 'Vide']), 70);

    expect(chunks.map(c => [c.title, c.part, c.parts])).toEqual([['Magie', 1, 2], ['Magie', 2, 2], ['Prières', 1, 1]]);
    expect(chunks[1].text).toBe(`### B\n${'y'.repeat(50)}`);
  });

  it('ajoute les sorts proposés à la suite, repliés, sans toucher à ceux du catalogue', () => {
    const existing = draft('Éclair de givre', { id: '7', description: 'Ma version.' });
    const values = { Portée: '12 m' };

    const out = addProposedSpells([existing], [
      proposed(' éclair de GIVRE ', { description: 'Version des règles.' }),
      proposed(' Voile de brume ', { level: '1', school: 'Illusion', values }),
      proposed('voile de brume'),
      proposed('  ')
    ]);

    expect(out.map(s => s.name)).toEqual(['Éclair de givre', 'Voile de brume']);
    expect(out[0]).toBe(existing);
    expect(out[0].description).toBe('Ma version.');
    expect(out[1]).toEqual({ name: 'Voile de brume', level: '1', school: 'Illusion', description: 'Un effet.',
      values: { Portée: '12 m' }, collapsed: true });
    out[1].values['Portée'] = 'soi';
    expect(values.Portée).toBe('12 m');
    expect(isInCatalogue(out, 'VOILE DE BRUME')).toBe(true);
    expect(isInCatalogue(out, ' ')).toBe(false);
  });
});
