import { Component, Input } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { TranslatePipe } from '@ngx-translate/core';
import { LucideAngularModule, ExternalLink, Search, WandSparkles, X } from 'lucide-angular';
import { NO_FILTER, SpellFilter, distinctValues, filterSpells, isFiltering } from '../../game-systems/spell-catalog.util';
import { CampaignSpells } from '../../services/campaign-spells.service';
import { Spell } from '../../services/spell.model';
import { SpellListComponent } from '../../shared/spell-list/spell-list.component';

/**
 * Onglet « Sorts » du mode jeu : le catalogue de sorts du système de la campagne sous la
 * main, cherchable instantanément (sans IA, hors ligne). Lecture seule : le catalogue se
 * modifie dans l'édition du système.
 */
@Component({
  selector: 'app-session-spells-panel',
  imports: [FormsModule, TranslatePipe, LucideAngularModule, SpellListComponent],
  templateUrl: './session-spells-panel.component.html',
  styleUrls: ['./session-spells-panel.component.scss']
})
export class SessionSpellsPanelComponent {
  readonly ExternalLink = ExternalLink;
  readonly Search = Search;
  readonly WandSparkles = WandSparkles;
  readonly X = X;

  /** Catalogue du système de la campagne (chargé par le panneau de référence). */
  @Input() catalog: CampaignSpells | null = null;

  filter: SpellFilter = { ...NO_FILTER };

  get spells(): Spell[] {
    return this.catalog?.spells ?? [];
  }

  get visibleSpells(): Spell[] {
    return filterSpells(this.spells, this.filter);
  }

  get filtering(): boolean {
    return isFiltering(this.filter);
  }

  get levels(): string[] {
    return distinctValues(this.spells, 'level');
  }

  get schools(): string[] {
    return distinctValues(this.spells, 'school');
  }

  clearFilter(): void {
    this.filter = { ...NO_FILTER };
  }

  /** Nouvel onglet : on ne quitte pas la séance pour corriger un sort. */
  openCatalogue(): void {
    if (!this.catalog?.gameSystemId) return;
    window.open(`/game-systems/${this.catalog.gameSystemId}/edit?tab=spells`, '_blank', 'noopener');
  }
}
