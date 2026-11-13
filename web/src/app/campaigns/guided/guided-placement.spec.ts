import { readFileSync } from 'node:fs';
import { join } from 'node:path';

import { Arc, Chapter, Scene } from '../../services/campaign.model';
import { GUIDED_INTENTS, findGuidedIntent } from './guided-intents';
import { GUIDED_METHODS, findGuidedMethod } from './guided-methods';
import { PlacementTree, placementContext } from './guided-placement';

/**
 * Où ranger l'aventure quand le contexte le dit déjà (arc d'origine, campagne encore
 * simple), et aide au choix de la méthode (genre de séance → méthode conseillée).
 */
const FRAGMENTS_DIR = join(process.cwd(), 'src/assets/i18n/fragments');

function arc(id: string, type: Arc['type'] = 'LINEAR', extra: Partial<Arc> = {}): Arc {
  return { id, name: id, campaignId: 'camp', type, ...extra } as Arc;
}

function chapter(id: string, arcId: string, extra: Partial<Chapter> = {}): Chapter {
  return { id, name: id, arcId, ...extra };
}

function tree(arcs: Arc[], chapters: Chapter[] = [], scenes: Scene[] = []): PlacementTree {
  const chaptersByArc: Record<string, Chapter[]> = {};
  for (const c of chapters) {
    chaptersByArc[c.arcId] = [...(chaptersByArc[c.arcId] ?? []), c];
  }
  const scenesByChapter: Record<string, Scene[]> = {};
  for (const s of scenes) {
    scenesByChapter[s.chapterId] = [...(scenesByChapter[s.chapterId] ?? []), s];
  }
  return { arcs, chaptersByArc, scenesByChapter };
}

describe('placement decided by the context', () => {
  it('puts the adventure in the linear arc the wizard was opened from', () => {
    const t = tree([arc('a1'), arc('a2')], [chapter('c1', 'a1'), chapter('c2', 'a2')]);
    expect(placementContext(t, 'a2')).toEqual({ mode: 'existing', arc: t.arcs[1], simple: false });
  });

  it('makes it a quest when opened from a quest arc', () => {
    const t = tree([arc('a1'), arc('hub', 'HUB')]);
    expect(placementContext(t, 'hub')).toEqual({ mode: 'quest', arc: t.arcs[1], simple: false });
  });

  it('creates a first arc silently in a campaign that has none (the technical arc does not count)', () => {
    expect(placementContext(tree([]), null)).toEqual({ mode: 'new', simple: true });
    expect(placementContext(tree([arc('sys', 'SYSTEM')]), null)).toEqual({ mode: 'new', simple: true });
  });

  it('fills the empty chapter of a flat campaign', () => {
    const t = tree([arc('a1')], [chapter('c1', 'a1')]);
    expect(placementContext(t, null)).toEqual({
      mode: 'existing', arc: t.arcs[0], simple: true, emptyChapter: t.chaptersByArc['a1'][0]
    });
  });

  it('adds a chapter next to the scenes already written in a flat campaign', () => {
    const t = tree([arc('a1')], [chapter('c1', 'a1')], [{ id: 's1', name: 'Scène', chapterId: 'c1' }]);
    const context = placementContext(t, null);
    expect(context?.mode).toBe('existing');
    expect(context?.simple).toBe(true);
    expect(context?.emptyChapter).toBeUndefined();
  });

  it('adds to the arc created by default without asking, even when opened from it', () => {
    const lone = arc('a1', 'LINEAR', { name: 'Arc principal' });
    const t = tree([lone], [chapter('c1', 'a1', { narrativeStakes: 'Le village brûle' }), chapter('c2', 'a1')]);
    expect(placementContext(t, null)).toEqual({ mode: 'existing', arc: lone, simple: true });
    expect(placementContext(t, 'a1')).toEqual({ mode: 'existing', arc: lone, simple: true });
  });

  it('asks the question in a campaign that is already organised', () => {
    const several = tree([arc('a1'), arc('a2')], [chapter('c1', 'a1')]);
    const written = tree([arc('a1')], [chapter('c1', 'a1', { narrativeStakes: 'Le village brûle' })]);
    const hubOnly = tree([arc('hub', 'HUB')]);
    expect(placementContext(several, null)).toBeNull();
    expect(placementContext(written, null)).toBeNull();
    expect(placementContext(hubOnly, null)).toBeNull();
  });

  it('ignores an unknown or technical arc given as context', () => {
    const t = tree([arc('a1'), arc('a2'), arc('sys', 'SYSTEM')], [chapter('c1', 'a1')]);
    expect(placementContext(t, 'ailleurs')).toBeNull();
    expect(placementContext(t, 'sys')).toBeNull();
  });
});

describe('guided intents', () => {
  it('points each kind of session to an existing method, and reaches every method', () => {
    for (const intent of GUIDED_INTENTS) {
      expect(findGuidedMethod(intent.method), intent.id).toBeDefined();
    }
    expect(new Set(GUIDED_INTENTS.map(i => i.method))).toEqual(new Set(GUIDED_METHODS.map(m => m.id)));
    expect(new Set(GUIDED_INTENTS.map(i => i.id)).size).toBe(GUIDED_INTENTS.length);
    expect(findGuidedIntent('mystery')?.method).toBe('investigation');
    expect(findGuidedIntent(null)).toBeUndefined();
  });

  for (const lang of ['fr', 'en'] as const) {
    it(`${lang}: every intent and every method has its chooser texts`, () => {
      const guided = JSON.parse(readFileSync(join(FRAGMENTS_DIR, `guided.${lang}.json`), 'utf-8')).guided;
      const filled = (value: unknown) => typeof value === 'string' && value.trim().length > 0;
      expect(filled(guided.intents.title)).toBe(true);
      expect(filled(guided.intents.advised)).toBe(true);
      for (const intent of GUIDED_INTENTS) {
        expect(filled(guided.intents[intent.id]?.label), `${intent.id}.label (${lang})`).toBe(true);
        expect(filled(guided.intents[intent.id]?.why), `${intent.id}.why (${lang})`).toBe(true);
      }
      for (const method of GUIDED_METHODS) {
        expect(filled(guided[method.i18nKey]?.fits), `${method.i18nKey}.fits (${lang})`).toBe(true);
      }
    });
  }
});
