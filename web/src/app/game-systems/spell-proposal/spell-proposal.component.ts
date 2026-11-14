import { Component, EventEmitter, Input, OnDestroy, OnInit, Output, inject } from '@angular/core';
import { TranslatePipe } from '@ngx-translate/core';
import { LucideAngularModule, Sparkles } from 'lucide-angular';
import { Subscription } from 'rxjs';
import { GameSystemService } from '../../services/game-system.service';
import { LanguageService } from '../../services/language.service';
import { ProposedSpell, Spell } from '../../services/spell.model';
import { TemplateField } from '../../services/template.model';
import { summary } from '../spell-catalog.util';
import { cantripLabel, harmonizeSpells } from '../spell-harmonize.util';
import {
  ReadingChunk, RuleText, chunksFor, isInCatalogue, suggestedSections
} from '../spell-proposal.util';

/** Un sort relevé, et la section où il a été trouvé. */
interface FoundSpell {
  spell: ProposedSpell;
  source: string;
}

/**
 * `choose` : choix des sections ; `reading` : lecture en cours ; `paused` : arrêtée par une
 * erreur (on peut reprendre) ; `done` : terminée ou arrêtée par l'utilisateur.
 */
type Stage = 'choose' | 'reading' | 'paused' | 'done';

/**
 * Proposition de sorts à partir des règles : le MJ coche les sections qui décrivent des
 * sorts, l'IA les lit morceau par morceau (un appel par morceau, pour montrer l'avancement
 * et pouvoir s'arrêter), puis il coche les sorts à ajouter au catalogue.
 *
 * Rien n'est enregistré ici, et aucun sort du catalogue n'est modifié : le composant ne fait
 * que remettre au parent les sorts cochés.
 */
@Component({
  selector: 'app-spell-proposal',
  imports: [TranslatePipe, LucideAngularModule],
  templateUrl: './spell-proposal.component.html',
  styleUrls: ['./spell-proposal.component.scss']
})
export class SpellProposalComponent implements OnInit, OnDestroy {
  readonly Sparkles = Sparkles;

  private readonly service = inject(GameSystemService);
  private readonly language = inject(LanguageService);

  /** Règles affichées dans l'éditeur (enregistrées ou non). */
  @Input() rules: RuleText[] = [];
  @Input() systemName = '';
  /** Champs du modèle de sort, que l'IA remplit quand le texte donne leur valeur. */
  @Input() fields: TemplateField[] = [];
  /**
   * Sorts déjà dans le catalogue : jamais proposés une seconde fois. Leurs niveaux et leurs
   * écoles servent aussi de modèle d'écriture aux sorts proposés.
   */
  @Input() catalogue: Spell[] = [];

  /** Sorts cochés que le parent ajoute au catalogue. */
  @Output() add = new EventEmitter<ProposedSpell[]>();
  @Output() closed = new EventEmitter<void>();

  stage: Stage = 'choose';
  selectedSections = new Set<string>();
  chunks: ReadingChunk[] = [];
  /** Rang (à partir de 0) du morceau en cours de lecture, ou du prochain à lire. */
  index = 0;
  found: FoundSpell[] = [];
  /** Noms (en minuscules) des sorts cochés. */
  selected = new Set<string>();
  dropped = 0;
  error = '';
  /** Nombre de sorts ajoutés au dernier clic (message de confirmation). */
  added: number | null = null;

  private sub: Subscription | null = null;

  ngOnInit(): void {
    this.selectedSections = new Set(suggestedSections(this.rules));
  }

  ngOnDestroy(): void {
    this.sub?.unsubscribe();
  }

  // ─────────────── Choix des sections ───────────────

  isSectionSelected(title: string): boolean {
    return this.selectedSections.has(title);
  }

  toggleSection(title: string): void {
    if (!this.selectedSections.delete(title)) this.selectedSections.add(title);
  }

  /** Nombre de morceaux que représentent les sections cochées (un appel à l'IA chacun). */
  get plannedChunks(): number {
    return chunksFor(this.rules, this.selectedSections).length;
  }

  // ─────────────── Lecture ───────────────

  start(): void {
    this.chunks = chunksFor(this.rules, this.selectedSections);
    if (!this.chunks.length) return;
    this.index = 0;
    this.found = [];
    this.selected = new Set<string>();
    this.dropped = 0;
    this.added = null;
    this.readNext();
  }

  get currentChunk(): ReadingChunk | null {
    return this.chunks[this.index] ?? null;
  }

  private readNext(): void {
    const chunk = this.currentChunk;
    if (!chunk) {
      this.stage = 'done';
      return;
    }
    this.stage = 'reading';
    this.error = '';
    this.sub?.unsubscribe();
    this.sub = this.service.proposeSpells({
      systemName: this.systemName.trim(),
      sectionTitle: chunk.title,
      text: chunk.text,
      fields: this.fields,
      avoid: [...this.catalogue.map(s => s.name), ...this.found.map(f => f.spell.name)].filter(n => n?.trim())
    }).subscribe({
      next: response => {
        // D'un morceau à l'autre, l'IA n'écrit pas un niveau ou une école de la même façon
        // (« 1 », « Niveau 1 » ; « Tour », « Cantrip ») : une seule écriture, alignée sur le
        // catalogue et sur les sorts déjà relevés.
        const incoming = harmonizeSpells(response.spells ?? [], cantripLabel(this.language.current),
          [...this.catalogue, ...this.found.map(f => f.spell)]).spells;
        for (const spell of incoming) {
          if (this.found.some(f => this.key(f.spell.name) === this.key(spell.name))) continue;
          this.found.push({ spell, source: chunk.title });
          if (!this.isInCatalogue(spell.name)) this.selected.add(this.key(spell.name));
        }
        this.dropped += response.dropped ?? 0;
        this.index++;
        this.readNext();
      },
      error: err => {
        const reason: unknown = err?.error?.error ?? err?.error?.message;
        this.error = typeof reason === 'string' ? reason : '';
        this.stage = 'paused';
      }
    });
  }

  /** Arrête la lecture : les sorts déjà trouvés restent proposés. */
  stop(): void {
    this.sub?.unsubscribe();
    this.stage = 'done';
  }

  /** Reprend au morceau qui a échoué. */
  resume(): void {
    this.readNext();
  }

  /** La lecture est-elle allée au bout des morceaux ? */
  get complete(): boolean {
    return this.index >= this.chunks.length;
  }

  // ─────────────── Sorts trouvés ───────────────

  private key(name: string): string {
    return name.trim().toLowerCase();
  }

  isInCatalogue(name: string): boolean {
    return isInCatalogue(this.catalogue, name);
  }

  isSelected(name: string): boolean {
    return !this.isInCatalogue(name) && this.selected.has(this.key(name));
  }

  toggle(name: string): void {
    const key = this.key(name);
    if (!this.selected.delete(key)) this.selected.add(key);
  }

  get selectedSpells(): ProposedSpell[] {
    return this.found.map(f => f.spell).filter(s => this.isSelected(s.name));
  }

  summaryOf(spell: ProposedSpell): string {
    return summary({ name: spell.name, description: spell.description, values: {} });
  }

  addSelected(): void {
    const chosen = this.selectedSpells;
    if (!chosen.length) return;
    this.add.emit(chosen);
    this.selected = new Set<string>();
    this.added = chosen.length;
  }

  close(): void {
    this.sub?.unsubscribe();
    this.closed.emit();
  }
}
