import { Injectable } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable } from 'rxjs';
import { GuidedSkeleton, GuidedSkeletonResult } from './guided-skeleton.model';
import { Chapter, Scene, SceneType } from './campaign.model';
import { GuidedSuggestRequest } from '../campaigns/guided/guided-assist';

/** Service HTTP des méthodes guidées (Mentor d'écriture, phase M3). */
@Injectable({ providedIn: 'root' })
export class GuidedSkeletonService {

  constructor(private http: HttpClient) {}

  create(campaignId: string, skeleton: GuidedSkeleton): Observable<GuidedSkeletonResult> {
    return this.http.post<GuidedSkeletonResult>(`/api/campaigns/${campaignId}/guided-skeleton`, skeleton);
  }

  /** IA : réponses proposées aux questions d'une méthode, à partir de l'idée du MJ (rien n'est enregistré). */
  suggest(campaignId: string, request: GuidedSuggestRequest): Observable<{ answers: Record<string, string> }> {
    return this.http.post<{ answers: Record<string, string> }>(`/api/campaigns/${campaignId}/guided-assist`, request);
  }

  /** Rattache un chapitre à une méthode, ou l'en détache (`null`) : ses scènes perdent alors leur rôle. */
  setChapterMethod(chapterId: string, method: string | null): Observable<Chapter> {
    return this.http.put<Chapter>(`/api/chapters/${chapterId}/guided-method`, { method });
  }

  /** Donne à une scène un rôle de la méthode de son chapitre, ou le retire (`null`). */
  setSceneRole(sceneId: string, role: string | null): Observable<Scene> {
    return this.http.put<Scene>(`/api/scenes/${sceneId}/guided-role`, { role });
  }

  /** Crée, à la fin du chapitre, la scène qui tient un rôle resté sans scène. */
  createRoleScene(chapterId: string, name: string, type: SceneType, role: string): Observable<Scene> {
    return this.http.post<Scene>('/api/scenes/guided', { chapterId, name, type, role });
  }
}
