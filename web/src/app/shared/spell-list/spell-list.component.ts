import { Component, Input } from '@angular/core';
import { TranslatePipe } from '@ngx-translate/core';
import { LucideAngularModule, ChevronDown, ChevronRight } from 'lucide-angular';
import { Spell } from '../../services/spell.model';
import { TemplateField } from '../../services/template.model';

/**
 * Liste de sorts en lecture : une carte par sort, repliée par défaut (niveau, nom, école),
 * qui s'ouvre sur ses caractéristiques et sa description. Sert au mode séance et aux fiches.
 */
@Component({
  selector: 'app-spell-list',
  imports: [TranslatePipe, LucideAngularModule],
  templateUrl: './spell-list.component.html',
  styleUrls: ['./spell-list.component.scss']
})
export class SpellListComponent {
  readonly ChevronDown = ChevronDown;
  readonly ChevronRight = ChevronRight;

  @Input() spells: Spell[] = [];
  /** Champs propres au système, dans l'ordre où les afficher. */
  @Input() fields: TemplateField[] = [];

  /** Sorts ouverts (par objet : un sort sans identifiant s'ouvre aussi). */
  private opened = new Set<Spell>();

  isOpen(spell: Spell): boolean {
    return this.opened.has(spell);
  }

  toggle(spell: Spell): void {
    if (!this.opened.delete(spell)) this.opened.add(spell);
  }

  /** Caractéristiques renseignées du sort, dans l'ordre du modèle. */
  valuesOf(spell: Spell): { name: string; value: string }[] {
    return this.fields
      .map(field => ({ name: field.name, value: String(spell.values?.[field.name] ?? '').trim() }))
      .filter(entry => entry.name?.trim() && entry.value);
  }
}
