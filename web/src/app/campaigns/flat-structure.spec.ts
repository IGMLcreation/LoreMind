import { readFileSync } from 'node:fs';
import { join } from 'node:path';

import { DEFAULT_ARC_NAMES, flatContainer, implicitArc } from './flat-structure';
import { Arc, Chapter } from '../services/campaign.model';

describe('flatContainer (mode plat)', () => {
  const arc = (extra: Partial<Arc> = {}): Arc => ({ id: 'a1', name: 'Arc principal', campaignId: 'c', type: 'LINEAR', ...extra } as Arc);
  const chapter = (extra: Partial<Chapter> = {}): Chapter => ({ id: 'ch1', name: 'Chapitre 1', arcId: 'a1', ...extra } as Chapter);

  it('flattens a single empty arc with a single empty chapter', () => {
    expect(flatContainer([arc()], { a1: [chapter()] })?.chapter.id).toBe('ch1');
  });

  it('keeps the structure once the chapter or the arc has written content', () => {
    expect(flatContainer([arc()], { a1: [chapter({ gmNotes: 'Le notaire est coupable' })] })).toBeNull();
    expect(flatContainer([arc()], { a1: [chapter({ description: "L'affaire commence" })] })).toBeNull();
    expect(flatContainer([arc({ hooks: '- Un ami disparaît' })], { a1: [chapter()] })).toBeNull();
    expect(flatContainer([arc({ illustrationImageIds: ['img'] })], { a1: [chapter()] })).toBeNull();
  });

  it('ignores names and blank text', () => {
    expect(flatContainer([arc({ name: 'Ma campagne', stakes: '   ' })], { a1: [chapter({ name: 'Début' })] })).not.toBeNull();
  });

  it('never flattens a HUB arc, several chapters or several arcs (system arc ignored)', () => {
    expect(flatContainer([arc({ type: 'HUB' })], { a1: [chapter()] })).toBeNull();
    expect(flatContainer([arc()], { a1: [chapter(), chapter({ id: 'ch2' })] })).toBeNull();
    expect(flatContainer([arc(), arc({ id: 'a2' })], { a1: [chapter()], a2: [] })).toBeNull();
    expect(flatContainer([arc(), arc({ id: 'sys', type: 'SYSTEM' })], { a1: [chapter()] })).not.toBeNull();
  });
});

describe('implicitArc (arc créé d\'office, non montré comme un arc)', () => {
  const arc = (extra: Partial<Arc> = {}): Arc => ({ id: 'a1', name: 'Arc principal', campaignId: 'c', type: 'LINEAR', ...extra } as Arc);

  it('recognises the lone, empty arc that still has its default name, in either language', () => {
    expect(implicitArc([arc()])?.id).toBe('a1');
    expect(implicitArc([arc({ name: 'Main arc' })])?.id).toBe('a1');
    expect(implicitArc([arc(), arc({ id: 'sys', type: 'SYSTEM' })])?.id).toBe('a1');
  });

  it('keeps an arc the author named, wrote in, or made a quest arc', () => {
    expect(implicitArc([arc({ name: 'La saison des cendres' })])).toBeNull();
    expect(implicitArc([arc({ stakes: 'La vallée brûle' })])).toBeNull();
    expect(implicitArc([arc({ illustrationImageIds: ['img'] })])).toBeNull();
    expect(implicitArc([arc({ type: 'HUB' })])).toBeNull();
  });

  it('never applies once the campaign has several arcs, or none', () => {
    expect(implicitArc([arc(), arc({ id: 'a2' })])).toBeNull();
    expect(implicitArc([])).toBeNull();
  });

  it('agrees with the core on the default arc names', () => {
    const java = readFileSync(join(process.cwd(),
      '../core/src/main/java/com/loremind/application/campaigncontext/ImplicitArc.java'), 'utf-8');
    const names = /DEFAULT_NAMES = List\.of\(([^)]*)\)/.exec(java)?.[1] ?? '';
    expect([...names.matchAll(/"([^"]+)"/g)].map(m => m[1])).toEqual(DEFAULT_ARC_NAMES);
  });

  it('has the wording that does not name the arc, for the only rule that would', () => {
    const dir = join(process.cwd(), 'src/assets/i18n/fragments');
    for (const lang of ['fr', 'en']) {
      const rule = JSON.parse(readFileSync(join(dir, `writing-review.${lang}.json`), 'utf-8'))
        .writingReview.rules['WRITE-009-SINGLE-ENDING'];
      expect(rule.observationNoArc, lang).toContain('{{entity}}');
      expect(rule.observationNoArc, lang).not.toContain('{{arc}}');
    }
  });

  it('knows the default arc name of every language', () => {
    const dir = join(process.cwd(), 'src/assets/i18n/fragments');
    for (const lang of ['fr', 'en']) {
      const name = JSON.parse(readFileSync(join(dir, `campaigns-top.${lang}.json`), 'utf-8')).campaignDetail.defaultArcName;
      expect(DEFAULT_ARC_NAMES, lang).toContain(name);
    }
  });
});
