import { Component, EventEmitter, Input, Output } from '@angular/core';
import { TranslatePipe } from '@ngx-translate/core';
import { LucideAngularModule, Plus } from 'lucide-angular';

import { BlockChoice } from '../../campaigns/entity-blocks';

/**
 * « Ajouter une rubrique » : les rubriques optionnelles d'une fiche qui ne sont pas encore
 * affichées (voir `campaigns/entity-blocks.ts`). Ne s'affiche pas s'il n'en reste aucune.
 *
 * Usage : <app-block-adder [choices]="addableBlocks" (add)="addBlock($event)"></app-block-adder>
 */
@Component({
  selector: 'app-block-adder',
  imports: [TranslatePipe, LucideAngularModule],
  template: `
    @if (choices.length > 0) {
      <div class="block-adder">
        <span class="block-adder-title">{{ 'entityBlocks.title' | translate }}</span>
        <div class="block-adder-row">
          @for (choice of choices; track choice.id) {
            <button type="button" class="block-chip" (click)="add.emit(choice.id)">
              <lucide-icon [img]="Plus" [size]="13"></lucide-icon>
              {{ choice.labelKey | translate }}
            </button>
          }
        </div>
        <small class="block-adder-hint">{{ 'entityBlocks.hint' | translate }}</small>
      </div>
    }
  `,
  styles: [`
    :host { display: block; }
    .block-adder {
      display: flex;
      flex-direction: column;
      gap: 0.5rem;
      padding: 0.85rem 1rem;
      border: 1px dashed var(--color-border, #374151);
      border-radius: 10px;
    }
    .block-adder-title {
      color: var(--color-text, #e0e0e0);
      font-size: 0.875rem;
      font-weight: 500;
    }
    .block-adder-row {
      display: flex;
      flex-wrap: wrap;
      gap: 0.4rem;
    }
    .block-chip {
      display: inline-flex;
      align-items: center;
      gap: 0.3rem;
      padding: 0.35rem 0.75rem;
      background: var(--color-bg, #1f2937);
      border: 1px solid var(--color-border, #374151);
      border-radius: 999px;
      color: var(--color-text, #e0e0e0);
      font-size: 0.82rem;
      cursor: pointer;
    }
    .block-chip:hover { border-color: var(--color-primary, #6c63ff); }
    .block-chip:focus-visible { outline: 2px solid var(--color-primary, #6c63ff); outline-offset: 2px; }
    .block-adder-hint {
      color: var(--color-text-muted, #9aa0aa);
      font-size: 0.78rem;
      font-style: italic;
    }
  `]
})
export class BlockAdderComponent {
  readonly Plus = Plus;

  @Input() choices: BlockChoice[] = [];
  /** Identifiant de la rubrique demandée. */
  @Output() add = new EventEmitter<string>();
}
