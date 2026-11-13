import { Component, inject } from '@angular/core';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { LucideAngularModule, ArrowLeft, ArrowRight, Sparkles } from 'lucide-angular';
import { TranslatePipe } from '@ngx-translate/core';
import { GUIDED_METHODS } from '../guided-methods';
import { GuidedMethod } from '../guided-method.model';
import { GUIDED_INTENTS, GuidedIntent } from '../guided-intents';

/**
 * Choix d'une méthode guidée (Mentor d'écriture). Le MJ dit d'abord quel genre de séance il
 * veut écrire : la méthode qui y répond passe en tête, avec la raison de ce conseil. Chaque
 * carte dit à qui la méthode convient et le nombre de scènes qu'elle crée.
 * Route : /campaigns/:campaignId/guided
 */
@Component({
  selector: 'app-guided-chooser',
  imports: [RouterLink, TranslatePipe, LucideAngularModule],
  templateUrl: './guided-chooser.component.html',
  styleUrls: ['./guided-chooser.component.scss']
})
export class GuidedChooserComponent {
  readonly ArrowLeft = ArrowLeft;
  readonly ArrowRight = ArrowRight;
  readonly Sparkles = Sparkles;
  readonly intents = GUIDED_INTENTS;
  readonly campaignId = inject(ActivatedRoute).snapshot.paramMap.get('campaignId') ?? '';

  /** Genre de séance choisi (aucun : les méthodes sont listées dans leur ordre naturel). */
  intent: GuidedIntent | null = null;
  /** Méthodes dans l'ordre d'affichage : la méthode conseillée d'abord. */
  methods: GuidedMethod[] = GUIDED_METHODS;

  choose(intent: GuidedIntent): void {
    this.intent = this.intent?.id === intent.id ? null : intent;
    const advised = this.intent?.method;
    this.methods = advised
      ? [...GUIDED_METHODS].sort((a, b) => Number(b.id === advised) - Number(a.id === advised))
      : GUIDED_METHODS;
  }

  isAdvised(method: GuidedMethod): boolean {
    return method.id === this.intent?.method;
  }

  /** Nombre de scènes produites (brouillon vide : la structure ne dépend pas des réponses). */
  sceneCount(method: GuidedMethod): number {
    return method.toDraft({}).scenes.length;
  }
}
