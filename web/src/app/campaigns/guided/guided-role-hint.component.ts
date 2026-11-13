import { Component, Input, OnChanges } from '@angular/core';
import { RouterLink } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { LucideAngularModule, Compass } from 'lucide-angular';

import { Chapter, Scene } from '../../services/campaign.model';
import { GuidedMethod, GuidedRole } from './guided-method.model';
import { methodOf, roleOf } from './guided-roles';

/**
 * Rappel, sur les écrans d'une scène, du rôle qu'elle tient dans la méthode guidée de son
 * chapitre : ce que ce temps de l'aventure doit accomplir, avec un exemple. N'affiche rien
 * pour une scène sans rôle (ou un chapitre sans méthode).
 */
@Component({
  selector: 'app-guided-role-hint',
  imports: [RouterLink, TranslatePipe, LucideAngularModule],
  template: `
    @if (method && role) {
      <aside class="hint">
        <p class="hint-head">
          <lucide-icon [img]="Compass" [size]="14"></lucide-icon>
          <span class="hint-method">{{ k('name') | translate }}</span>
          <strong>{{ k('steps.' + role.id + '.title') | translate }}</strong>
        </p>
        <p class="hint-why">{{ k('steps.' + role.id + '.why') | translate }}</p>
        <details>
          <summary>{{ 'guided.exampleLabel' | translate }}</summary>
          <p>{{ k('steps.' + role.id + '.example') | translate }}</p>
        </details>
        @if (chapterLink) {
          <a class="hint-link" [routerLink]="chapterLink">{{ 'guided.structure.seeChapter' | translate }}</a>
        }
      </aside>
    }
  `,
  styles: [`
    :host { display: block; }
    .hint {
      margin: 0 0 1.25rem;
      padding: 0.75rem 0.95rem;
      border-radius: 8px;
      background: rgba(251, 191, 36, 0.06);
      border: 1px solid rgba(251, 191, 36, 0.25);
      border-left: 3px solid #fbbf24;
    }
    p { margin: 0; line-height: 1.5; }
    .hint-head {
      display: flex;
      align-items: center;
      flex-wrap: wrap;
      gap: 0.4rem;
      font-size: 0.86rem;
      color: #f3f4f6;
    }
    .hint-head lucide-icon { color: #fbbf24; }
    .hint-method { color: #fbbf24; font-size: 0.74rem; text-transform: uppercase; letter-spacing: 0.06em; }
    .hint-why { margin-top: 0.3rem; font-size: 0.84rem; color: #d1d5db; }
    details { margin-top: 0.4rem; font-size: 0.82rem; color: #9ca3af; }
    summary { cursor: pointer; color: #a5b4fc; }
    summary:focus-visible { outline: 2px solid #6c63ff; outline-offset: 2px; border-radius: 4px; }
    details p { margin-top: 0.3rem; font-style: italic; }
    .hint-link {
      display: inline-block;
      margin-top: 0.45rem;
      font-size: 0.78rem;
      color: #a5b4fc;
      text-decoration: none;
    }
    .hint-link:hover { color: #c7d2fe; text-decoration: underline; }
    .hint-link:focus-visible { outline: 2px solid #6c63ff; outline-offset: 2px; border-radius: 4px; }
  `]
})
export class GuidedRoleHintComponent implements OnChanges {
  readonly Compass = Compass;

  /** Chapitre de la scène (il porte la méthode). */
  @Input() chapter: Chapter | null | undefined = null;
  @Input() scene: Scene | null | undefined = null;
  /** Lien vers la vue du chapitre, où toute la structure est visible (omis : pas de lien). */
  @Input() chapterLink: string[] | null = null;

  method: GuidedMethod | null = null;
  role: GuidedRole | null = null;

  ngOnChanges(): void {
    this.method = methodOf(this.chapter);
    this.role = roleOf(this.method, this.scene);
  }

  k(path: string): string {
    return `guided.${this.method?.i18nKey}.${path}`;
  }
}
