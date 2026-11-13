import { Component, Input, OnChanges, OnDestroy, SimpleChanges } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { TranslatePipe } from '@ngx-translate/core';
import { LucideAngularModule, Plus, Search, WandSparkles, X } from 'lucide-angular';
import { Observable, Subscription, of } from 'rxjs';
import { catchError, map } from 'rxjs/operators';
import { CampaignSpellsService, SpellSheet } from '../../services/campaign-spells.service';
import { Spell } from '../../services/spell.model';
import { TemplateField } from '../../services/template.model';
import { SpellListComponent } from '../../shared/spell-list/spell-list.component';
import { MAX_SUGGESTIONS, addableSpells, knownSpells, sameIds } from './sheet-spells.util';

/**
 * Sorts connus d'une fiche (PJ, PNJ ou ennemi), choisis dans le catalogue du système de la
 * campagne.
 *
 * `mode="view"` les donne à lire ; `mode="edit"` permet d'en ajouter et d'en retirer. En
 * édition rien n'est enregistré ici : l'écran de la fiche appelle {@link save} une fois la
 * fiche enregistrée, y compris pour une fiche tout juste créée.
 *
 * Le bloc ne s'affiche pas quand le système n'a pas de catalogue (ou, en lecture, quand la
 * fiche ne connaît aucun sort) : les fiches des systèmes sans magie restent comme avant.
 */
@Component({
  selector: 'app-sheet-spells',
  imports: [FormsModule, TranslatePipe, LucideAngularModule, SpellListComponent],
  templateUrl: './sheet-spells.component.html',
  styleUrls: ['./sheet-spells.component.scss']
})
export class SheetSpellsComponent implements OnChanges, OnDestroy {
  readonly Plus = Plus;
  readonly Search = Search;
  readonly WandSparkles = WandSparkles;
  readonly X = X;
  readonly maxSuggestions = MAX_SUGGESTIONS;

  @Input() campaignId: string | null = null;
  @Input() sheet: SpellSheet = 'character';
  /** Identifiant de la fiche ; absent pendant sa création. */
  @Input() ownerId: string | null = null;
  @Input() mode: 'view' | 'edit' = 'view';

  catalogue: Spell[] = [];
  fields: TemplateField[] = [];
  /** Sorts connus, dans l'ordre choisi. */
  spellIds: string[] = [];
  query = '';
  /** Les sorts connus n'ont pas pu être lus : on ne les enregistre pas, pour ne pas les effacer. */
  loadFailed = false;
  saveFailed = false;

  /** Sorts connus tels que lus sur le serveur (null tant qu'ils ne l'ont pas été). */
  private savedIds: string[] | null = null;
  private catalogueSub: Subscription | null = null;
  private knownSub: Subscription | null = null;

  constructor(private service: CampaignSpellsService) {}

  ngOnChanges(changes: SimpleChanges): void {
    if (changes['campaignId']) this.loadCatalogue();
    if (changes['ownerId'] || changes['sheet']) this.loadKnown();
  }

  ngOnDestroy(): void {
    this.catalogueSub?.unsubscribe();
    this.knownSub?.unsubscribe();
  }

  private loadCatalogue(): void {
    this.catalogueSub?.unsubscribe();
    this.catalogue = [];
    this.fields = [];
    if (!this.campaignId) return;
    this.catalogueSub = this.service.catalogue(this.campaignId).subscribe(result => {
      this.catalogue = result.spells;
      this.fields = result.template;
    });
  }

  private loadKnown(): void {
    this.knownSub?.unsubscribe();
    this.loadFailed = false;
    this.saveFailed = false;
    this.spellIds = [];
    // Fiche en cours de création : elle ne connaît encore aucun sort.
    this.savedIds = this.ownerId ? null : [];
    if (!this.ownerId) return;
    this.knownSub = this.service.known(this.sheet, this.ownerId).subscribe({
      next: ids => {
        this.savedIds = ids;
        this.spellIds = [...ids];
      },
      error: () => { this.loadFailed = true; }
    });
  }

  // ─────────────── Lecture ───────────────

  get known(): Spell[] {
    return knownSpells(this.catalogue, this.spellIds);
  }

  /** Le bloc a-t-il quelque chose à montrer ? */
  get visible(): boolean {
    if (this.catalogue.length === 0) return false;
    return this.mode === 'edit' || this.known.length > 0;
  }

  // ─────────────── Édition ───────────────

  /** Sorts proposés à l'ajout (les premiers seulement : la recherche affine). */
  get addable(): Spell[] {
    return addableSpells(this.catalogue, this.spellIds, this.query);
  }

  add(spell: Spell): void {
    if (!spell.id || this.spellIds.includes(String(spell.id))) return;
    this.spellIds = [...this.spellIds, String(spell.id)];
    this.query = '';
  }

  remove(spell: Spell): void {
    this.spellIds = this.spellIds.filter(id => id !== String(spell.id));
  }

  /**
   * Enregistre les sorts connus de la fiche `ownerId` (celle qui vient d'être enregistrée ou
   * créée). Renvoie `false` si l'enregistrement a échoué ; `true` sinon, y compris quand il
   * n'y avait rien à enregistrer.
   */
  save(ownerId: string | null | undefined): Observable<boolean> {
    this.saveFailed = false;
    // Rien à faire : pas de catalogue, sorts connus jamais lus, ou liste inchangée.
    if (!ownerId || this.catalogue.length === 0 || this.savedIds === null || sameIds(this.savedIds, this.spellIds)) {
      return of(true);
    }
    return this.service.saveKnown(this.sheet, ownerId, this.spellIds).pipe(
      map(ids => {
        this.savedIds = ids;
        return true;
      }),
      catchError(() => {
        this.saveFailed = true;
        return of(false);
      })
    );
  }
}
