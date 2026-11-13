import { Injectable } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable } from 'rxjs';
import {
  RuleDrillReview, RuleDrillReviewRequest, RuleDrillSeries, RuleDrillSeriesRequest, RuleTrainingOptions
} from './rule-training.model';

/** Service HTTP de l'entraînement aux règles d'une campagne. Rien n'est enregistré côté serveur. */
@Injectable({ providedIn: 'root' })
export class RuleTrainingService {
  constructor(private http: HttpClient) {}

  private url(campaignId: string): string {
    return `/api/campaigns/${campaignId}/rule-training`;
  }

  /** Sections de règles et scènes proposées au choix. */
  options(campaignId: string): Observable<RuleTrainingOptions> {
    return this.http.get<RuleTrainingOptions>(`${this.url(campaignId)}/options`);
  }

  /** Une série de situations, corrigé compris : un appel à l'IA, qui peut durer quelques minutes. */
  series(campaignId: string, request: RuleDrillSeriesRequest): Observable<RuleDrillSeries> {
    return this.http.post<RuleDrillSeries>(`${this.url(campaignId)}/series`, request);
  }

  /** Compare la décision écrite par le MJ aux règles et au corrigé. */
  review(campaignId: string, request: RuleDrillReviewRequest): Observable<RuleDrillReview> {
    return this.http.post<RuleDrillReview>(`${this.url(campaignId)}/review`, request);
  }
}
