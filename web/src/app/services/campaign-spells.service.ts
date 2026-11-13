import { Injectable } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable, of } from 'rxjs';
import { catchError, map, switchMap } from 'rxjs/operators';
import { CampaignService } from './campaign.service';
import { GameSystemService } from './game-system.service';
import { Spell } from './spell.model';
import { TemplateField } from './template.model';

/** Fiche qui peut connaître des sorts. */
export type SpellSheet = 'character' | 'npc' | 'enemy';

/** Catalogue de sorts du système d'une campagne (vide si la campagne n'a pas de système). */
export interface CampaignSpells {
  gameSystemId: string | null;
  /** Champs propres au système portés par chaque sort. */
  template: TemplateField[];
  spells: Spell[];
}

const NO_SPELLS: CampaignSpells = { gameSystemId: null, template: [], spells: [] };

/**
 * Les sorts vus depuis une campagne : le catalogue du système de la campagne (pour le mode
 * séance et les fiches), et les sorts connus d'une fiche (PJ, PNJ ou ennemi).
 */
@Injectable({ providedIn: 'root' })
export class CampaignSpellsService {

  constructor(
    private http: HttpClient,
    private campaignService: CampaignService,
    private gameSystemService: GameSystemService
  ) {}

  /**
   * Catalogue du système de la campagne. Une campagne sans système, ou un catalogue
   * illisible, donne un catalogue vide : les écrans qui l'utilisent n'affichent alors rien.
   */
  catalogue(campaignId: string): Observable<CampaignSpells> {
    return this.campaignService.getCampaignById(campaignId).pipe(
      switchMap(campaign => {
        const gameSystemId = campaign.gameSystemId ?? null;
        if (!gameSystemId) return of(NO_SPELLS);
        return this.gameSystemService.getSpells(gameSystemId).pipe(
          map(catalog => ({ gameSystemId, template: catalog.template ?? [], spells: catalog.spells ?? [] })),
          catchError(() => of({ ...NO_SPELLS, gameSystemId })));
      }),
      catchError(() => of(NO_SPELLS))
    );
  }

  /** Identifiants des sorts connus d'une fiche, dans l'ordre choisi. */
  known(sheet: SpellSheet, ownerId: string): Observable<string[]> {
    return this.http.get<{ spellIds: string[] }>(`/api/sheet-spells/${sheet}/${ownerId}`)
      .pipe(map(response => response.spellIds ?? []));
  }

  /** Remplace les sorts connus d'une fiche. */
  saveKnown(sheet: SpellSheet, ownerId: string, spellIds: string[]): Observable<string[]> {
    return this.http.put<{ spellIds: string[] }>(`/api/sheet-spells/${sheet}/${ownerId}`, { spellIds })
      .pipe(map(response => response.spellIds ?? []));
  }
}
