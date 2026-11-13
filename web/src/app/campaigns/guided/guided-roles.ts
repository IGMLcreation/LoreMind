import { Chapter, Scene } from '../../services/campaign.model';
import { GuidedMethod, GuidedRole, guidedRoles } from './guided-method.model';
import { findGuidedMethod } from './guided-methods';

/**
 * La méthode guidée d'un chapitre après sa création (logique pure, testée sans Angular) :
 * quelle méthode il suit, quelle scène tient quel rôle, quelles scènes restent hors méthode.
 */

/** Un temps de la méthode et la scène qui le tient (absente : rôle encore à écrire). */
export interface RoleRow {
  role: GuidedRole;
  scene: Scene | null;
}

/** Méthode suivie par le chapitre ; `null` sans méthode, ou si cette version ne la connaît pas. */
export function methodOf(chapter: Pick<Chapter, 'guidedMethod'> | null | undefined): GuidedMethod | null {
  return findGuidedMethod(chapter?.guidedMethod ?? null) ?? null;
}

/** Les rôles de la méthode, dans l'ordre, chacun avec sa scène. */
export function roleRows(method: GuidedMethod, scenes: Scene[]): RoleRow[] {
  return guidedRoles(method).map(role => ({
    role,
    scene: scenes.find(s => s.guidedRole === role.id) ?? null
  }));
}

/** Scènes du chapitre qui ne tiennent aucun rôle (candidates pour un rôle libre), par ordre. */
export function freeScenes(scenes: Scene[]): Scene[] {
  return scenes.filter(s => !s.guidedRole).sort((a, b) => (a.order ?? 0) - (b.order ?? 0));
}

/** Le rôle que tient la scène dans la méthode de son chapitre, s'il existe encore. */
export function roleOf(method: GuidedMethod | null, scene: Pick<Scene, 'guidedRole'> | null | undefined): GuidedRole | null {
  if (!method || !scene?.guidedRole) return null;
  return guidedRoles(method).find(r => r.id === scene.guidedRole) ?? null;
}
