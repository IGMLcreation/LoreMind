import { readFileSync } from 'node:fs';
import { join } from 'node:path';

import { Scene } from '../../services/campaign.model';
import { guidedRoles } from './guided-method.model';
import { GUIDED_METHODS } from './guided-methods';
import { freeScenes, methodOf, roleOf, roleRows } from './guided-roles';
import { FIVE_ROOM_METHOD } from './methods/five-room.method';
import { INVESTIGATION_METHOD } from './methods/investigation.method';

/**
 * La méthode guidée après la création du chapitre : rôles de chaque méthode, scène qui
 * tient chaque rôle, et accord avec le Core (la relecture y répète la liste des rôles).
 */
const SHAPES = join(process.cwd(), '../core/src/main/java/com/loremind/application/campaigncontext/GuidedMethodShapes.java');
const FRAGMENTS_DIR = join(process.cwd(), 'src/assets/i18n/fragments');

/** Rôles déclarés par le Core, par méthode (constantes Java résolues en identifiants). */
function coreShapes(): Record<string, string[]> {
  const java = readFileSync(SHAPES, 'utf-8');
  const ids = Object.fromEntries(
    [...java.matchAll(/static final String (\w+) = "([\w-]+)";/g)].map(m => [m[1], m[2]]));
  // Une ligne par méthode : `CONSTANTE, List.of("role1", "role2", …)`.
  const shapes: Record<string, string[]> = {};
  for (const line of java.split('\n')) {
    const at = line.indexOf(', List.of("');
    if (at < 0) continue;
    const method = ids[line.slice(0, at).trim()];
    if (method) shapes[method] = [...line.slice(at).matchAll(/"([\w-]+)"/g)].map(r => r[1]);
  }
  return shapes;
}

function scene(id: string, guidedRole?: string, order = 0): Scene {
  return { id, name: id, chapterId: 'c1', order, guidedRole };
}

describe('guided roles', () => {
  it('gives every scene of every method a role that is one of its steps', () => {
    for (const method of GUIDED_METHODS) {
      const roles = guidedRoles(method);
      expect(roles.length, method.id).toBe(method.toDraft({}).scenes.length);
      expect(new Set(roles.map(r => r.id)).size, method.id).toBe(roles.length);
      const stepIds = method.steps.map(s => s.id);
      for (const role of roles) {
        expect(stepIds, `${method.id} / ${role.id}`).toContain(role.id);
      }
    }
  });

  it('names the five rooms in order', () => {
    expect(guidedRoles(FIVE_ROOM_METHOD).map(r => r.id)).toEqual(['room1', 'room2', 'room3', 'room4', 'room5']);
  });

  it('agrees with the roles the core reviews', () => {
    const front = Object.fromEntries(GUIDED_METHODS.map(m => [m.id, guidedRoles(m).map(r => r.id)]));
    expect(coreShapes()).toEqual(front);
  });

  for (const lang of ['fr', 'en'] as const) {
    it(`${lang}: every role has a default scene name`, () => {
      const guided = JSON.parse(readFileSync(join(FRAGMENTS_DIR, `guided.${lang}.json`), 'utf-8')).guided;
      for (const method of GUIDED_METHODS) {
        for (const role of guidedRoles(method)) {
          const name = guided[method.i18nKey]?.defaults?.[role.id]?.name;
          expect(typeof name === 'string' && name.trim().length > 0, `${method.id} / ${role.id} (${lang})`).toBe(true);
        }
      }
    });
  }
});

describe('chapter structure', () => {
  it('finds the method a chapter follows, and nothing for an unknown or missing one', () => {
    expect(methodOf({ guidedMethod: 'investigation' })).toBe(INVESTIGATION_METHOD);
    expect(methodOf({ guidedMethod: 'heist' })).toBeNull();
    expect(methodOf({ guidedMethod: null })).toBeNull();
    expect(methodOf(null)).toBeNull();
  });

  it('pairs each role with the scene holding it, in method order', () => {
    const scenes = [scene('s-climax', 'room4'), scene('s-free'), scene('s-entry', 'room1')];
    const rows = roleRows(FIVE_ROOM_METHOD, scenes);
    expect(rows.map(r => r.role.id)).toEqual(['room1', 'room2', 'room3', 'room4', 'room5']);
    expect(rows.map(r => r.scene?.id ?? null)).toEqual(['s-entry', null, null, 's-climax', null]);
  });

  it('lists the scenes outside the method, by order', () => {
    const scenes = [scene('b', undefined, 2), scene('held', 'room1', 0), scene('a', undefined, 1)];
    expect(freeScenes(scenes).map(s => s.id)).toEqual(['a', 'b']);
  });

  it('resolves the role a scene holds, ignoring a role from another method', () => {
    expect(roleOf(FIVE_ROOM_METHOD, scene('s', 'room3'))?.id).toBe('room3');
    expect(roleOf(FIVE_ROOM_METHOD, scene('s', 'conclusion'))).toBeNull();
    expect(roleOf(FIVE_ROOM_METHOD, scene('s'))).toBeNull();
    expect(roleOf(null, scene('s', 'room3'))).toBeNull();
  });
});
