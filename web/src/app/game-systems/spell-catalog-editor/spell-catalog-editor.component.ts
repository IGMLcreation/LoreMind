import { Component, ElementRef, EventEmitter, Input, Output, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { TranslatePipe } from '@ngx-translate/core';
import {
  LucideAngularModule, ArrowDownNarrowWide, ChevronDown, ChevronRight, Plus, Search, Sparkles, Trash2, WandSparkles, X
} from 'lucide-angular';
import { LanguageService } from '../../services/language.service';
import { ProposedSpell } from '../../services/spell.model';
import { TemplateField } from '../../services/template.model';
import { TemplateFieldsEditorComponent } from '../../shared/template-fields-editor/template-fields-editor.component';
import {
  NO_FILTER, SpellDraft, SpellFilter, distinctValues, filterSpells, isFiltering, newSpell, sortByLevelThenName,
  summary, usableFields
} from '../spell-catalog.util';
import { cantripLabel, harmonizeSpells } from '../spell-harmonize.util';
import { SpellProposalComponent } from '../spell-proposal/spell-proposal.component';
import { RuleText, addProposedSpells } from '../spell-proposal.util';

/** Les deux vues de l'onglet : le catalogue, et les champs que porte chaque sort. */
export type SpellView = 'catalog' | 'fields';

/** Champs souvent utiles à un sort, proposés en ajout rapide (comme pour les fiches). */
const FIELD_SUGGESTIONS = ['Portée', 'Durée', 'Temps d\'incantation', 'Coût en mana', 'Composantes', 'Cible'];

/**
 * Onglet « Sorts » de l'édition d'un système : le catalogue des sorts eux-mêmes (un sort =
 * une fiche) et le modèle de sort (champs propres au système). Les règles de magie, elles,
 * restent dans l'onglet Règles.
 *
 * Le composant ne fait qu'éditer les listes que lui prête l'écran parent : rien n'est
 * enregistré ici, c'est l'enregistrement du système qui envoie le catalogue.
 */
@Component({
  selector: 'app-spell-catalog-editor',
  imports: [FormsModule, TranslatePipe, LucideAngularModule, TemplateFieldsEditorComponent, SpellProposalComponent],
  templateUrl: './spell-catalog-editor.component.html',
  styleUrls: ['./spell-catalog-editor.component.scss']
})
export class SpellCatalogEditorComponent {
  readonly ArrowDownNarrowWide = ArrowDownNarrowWide;
  readonly ChevronDown = ChevronDown;
  readonly ChevronRight = ChevronRight;
  readonly Plus = Plus;
  readonly Search = Search;
  readonly Sparkles = Sparkles;
  readonly Trash2 = Trash2;
  readonly WandSparkles = WandSparkles;
  readonly X = X;
  readonly views: SpellView[] = ['catalog', 'fields'];
  readonly fieldSuggestions = FIELD_SUGGESTIONS;

  private readonly host: ElementRef<HTMLElement> = inject(ElementRef);
  private readonly language = inject(LanguageService);

  /** Sorts du catalogue. La liste est remplacée (jamais modifiée sur place) à chaque ajout, retrait ou tri. */
  @Input() spells: SpellDraft[] = [];
  @Output() spellsChange = new EventEmitter<SpellDraft[]>();

  /** Modèle de sort : champs propres au système. */
  @Input() template: TemplateField[] = [];
  @Output() templateChange = new EventEmitter<TemplateField[]>();

  @Input() view: SpellView = 'catalog';
  @Output() viewChange = new EventEmitter<SpellView>();

  /** Règles affichées dans l'éditeur du système : la matière de la proposition de sorts. */
  @Input() rules: RuleText[] = [];
  @Input() systemName = '';

  filter: SpellFilter = { ...NO_FILTER };
  /** La proposition de sorts à partir des règles est-elle ouverte ? */
  proposing = false;
  /** Nombre de sorts réécrits par la dernière harmonisation (message de confirmation). */
  harmonized: number | null = null;
  /** Dernier calcul de `harmonizable`, tant que niveaux et écoles n'ont pas bougé. */
  private harmonizableCache: { signature: string; count: number } | null = null;

  selectView(view: SpellView): void {
    this.view = view;
    this.viewChange.emit(view);
  }

  // ─────────────── Catalogue ───────────────

  get visibleSpells(): SpellDraft[] {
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

  /** Champs du modèle affichés dans chaque sort. */
  get fields(): TemplateField[] {
    return usableFields(this.template);
  }

  summaryOf(spell: SpellDraft): string {
    return summary(spell);
  }

  clearFilter(): void {
    this.filter = { ...NO_FILTER };
  }

  // ─────────────── Niveaux et écoles écrits de la même façon ───────────────

  /**
   * Nombre de sorts dont le niveau ou l'école changerait à l'harmonisation (« Niveau 1 » →
   * « 1 », « Cantrip » → « Tour de magie », « Sorts de foudre » → « Foudre »…). Le bouton
   * n'apparaît que s'il y a quelque chose à faire.
   */
  get harmonizable(): number {
    const signature = this.language.current + '\u0001'
      + this.spells.map(s => `${s.level ?? ''}\u0002${s.school ?? ''}`).join('\u0001');
    if (this.harmonizableCache?.signature !== signature) {
      const count = harmonizeSpells(this.spells, cantripLabel(this.language.current)).changed;
      this.harmonizableCache = { signature, count };
    }
    return this.harmonizableCache.count;
  }

  /** Réécrit niveaux et écoles d'une seule façon. Rien n'est enregistré avant l'enregistrement du système. */
  harmonize(): void {
    const { spells, changed } = harmonizeSpells(this.spells, cantripLabel(this.language.current));
    if (!changed) return;
    this.clearFilter();
    this.spells = spells;
    this.harmonized = changed;
    this.spellsChange.emit(this.spells);
  }

  /** Nouveau sort en tête de liste, ouvert, le curseur dans son nom. */
  addSpell(): void {
    this.clearFilter();
    this.spells = [newSpell(), ...this.spells];
    this.spellsChange.emit(this.spells);
    setTimeout(() => this.host.nativeElement.querySelector<HTMLInputElement>('.spell-card .spell-name')?.focus());
  }

  removeSpell(spell: SpellDraft): void {
    this.spells = this.spells.filter(s => s !== spell);
    this.spellsChange.emit(this.spells);
  }

  toggle(spell: SpellDraft): void {
    spell.collapsed = !spell.collapsed;
  }

  /** Range le catalogue par niveau puis par nom, une fois : l'ordre ne bouge pas pendant la saisie. */
  sort(): void {
    this.spells.forEach(s => { s.collapsed = true; });
    this.spells = sortByLevelThenName(this.spells);
    this.spellsChange.emit(this.spells);
  }

  get allCollapsed(): boolean {
    return this.visibleSpells.length > 0 && this.visibleSpells.every(s => s.collapsed);
  }

  toggleAllCollapsed(): void {
    const collapsed = !this.allCollapsed;
    this.visibleSpells.forEach(s => { s.collapsed = collapsed; });
  }

  /** Ouvre un sort et l'amène à l'écran (appelé par le parent quand il bloque l'enregistrement). */
  reveal(spell: SpellDraft): void {
    this.clearFilter();
    this.selectView('catalog');
    spell.collapsed = false;
    const index = this.spells.indexOf(spell);
    setTimeout(() => this.host.nativeElement.querySelectorAll<HTMLElement>('.spell-card')[index]
      ?.scrollIntoView({ block: 'center' }));
  }

  /**
   * Ajoute au catalogue les sorts cochés dans la proposition, à la suite. Les sorts déjà
   * présents ne sont pas touchés ; rien n'est enregistré avant l'enregistrement du système.
   */
  onProposed(proposals: ProposedSpell[]): void {
    this.harmonized = null;
    this.clearFilter();
    this.spells = addProposedSpells(this.spells, proposals);
    this.spellsChange.emit(this.spells);
  }

  // ─────────────── Champs d'un sort ───────────────

  onTemplateChange(template: TemplateField[]): void {
    this.template = template;
    this.templateChange.emit(template);
  }
}
