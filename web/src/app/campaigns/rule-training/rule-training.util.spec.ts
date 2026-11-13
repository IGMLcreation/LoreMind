import { RuleTrainingSection } from '../../services/rule-training.model';
import {
  exceedsBudget, orderByPriority, readProgress, recordOutcome, sectionState, suggestedTitles, writeProgress
} from './rule-training.util';

/** Stockage en mémoire : le test ne dépend pas du navigateur. */
function memoryStorage(initial: Record<string, string> = {}): Storage {
  const data = new Map(Object.entries(initial));
  return {
    getItem: (key: string) => data.get(key) ?? null,
    setItem: (key: string, value: string) => { data.set(key, value); },
    removeItem: (key: string) => { data.delete(key); },
    clear: () => data.clear(),
    key: () => null,
    get length() { return data.size; }
  };
}

const section = (title: string, chars: number, ...suggestedFor: string[]): RuleTrainingSection =>
  ({ title, chars, suggestedFor });

describe('rule-training.util', () => {
  it('note une situation sans modifier la progression reçue', () => {
    const start = { Combat: { seen: 2, last: 'known' as const } };

    const next = recordOutcome(recordOutcome(start, ' Combat ', 'review'), 'Repos', 'known');

    expect(start).toEqual({ Combat: { seen: 2, last: 'known' } });
    expect(next).toEqual({ Combat: { seen: 3, last: 'review' }, Repos: { seen: 1, last: 'known' } });
    expect(recordOutcome(start, '  ', 'known')).toBe(start);
    expect(sectionState(next, 'Combat')).toBe('review');
    expect(sectionState(next, 'Repos')).toBe('seen');
    expect(sectionState(next, 'Magie')).toBe('new');
  });

  it('garde une section à revoir tant que la série en cours l’a signalée', () => {
    const flagged = recordOutcome({}, 'Combat', 'review');

    expect(recordOutcome(flagged, 'Combat', 'known', true)).toEqual({ Combat: { seen: 2, last: 'review' } });
    expect(recordOutcome(flagged, 'Combat', 'known')).toEqual({ Combat: { seen: 2, last: 'known' } });
  });

  it('range la progression par système et ignore un stockage abîmé', () => {
    const storage = memoryStorage({
      'loremind.ruleTraining.progress.g2': '{"Combat":{"seen":0,"last":"known"},"Repos":{"seen":1,"last":"review"},"X":3}',
      'loremind.ruleTraining.progress.g3': 'pas du json',
      'loremind.ruleTraining.progress.g4': '[1,2]'
    });

    writeProgress('g1', { Combat: { seen: 1, last: 'known' } }, storage);

    expect(readProgress('g1', storage)).toEqual({ Combat: { seen: 1, last: 'known' } });
    expect(readProgress('g2', storage)).toEqual({ Repos: { seen: 1, last: 'review' } });
    expect(readProgress('g3', storage)).toEqual({});
    expect(readProgress('g4', storage)).toEqual({});
    expect(readProgress('inconnu', storage)).toEqual({});
    expect(readProgress(null, storage)).toEqual({});
    writeProgress(null, { Combat: { seen: 1, last: 'known' } }, storage);
    expect(storage).toHaveLength(4);
  });

  it('envoie les sections à revoir en premier, puis les nouvelles, puis les moins vues', () => {
    const progress = {
      Combat: { seen: 5, last: 'known' as const },
      Magie: { seen: 1, last: 'known' as const },
      Repos: { seen: 2, last: 'review' as const }
    };

    expect(orderByPriority(['Combat', 'Magie', 'Voyage', 'Repos', 'Social'], progress))
      .toEqual(['Repos', 'Voyage', 'Social', 'Magie', 'Combat']);
    expect(orderByPriority(['B', 'A'], {})).toEqual(['B', 'A']);
  });

  it('conseille les sections selon les types de scène, sinon toutes', () => {
    const sections = [section('Combat', 10, 'ENCOUNTER'), section('Tests', 10, 'GENERIC', 'EVENT'), section('Repos', 10)];

    expect(suggestedTitles(sections, ['ENCOUNTER', 'EVENT'])).toEqual(['Combat', 'Tests']);
    expect(suggestedTitles(sections, [])).toEqual(['Tests']);
    expect(suggestedTitles(sections, ['NPC'])).toEqual(['Combat', 'Tests', 'Repos']);
  });

  it('signale des sections cochées qui dépassent ce que lit une série', () => {
    const sections = [section('A', 30_000), section('B', 9_000), section('C', 6_000), section('D', 500)];

    expect(exceedsBudget(sections, new Set(['A', 'B', 'C']))).toBe(false);
    expect(exceedsBudget(sections, new Set(['A', 'B', 'C', 'D']))).toBe(true);
    expect(exceedsBudget(sections, new Set())).toBe(false);
  });
});
