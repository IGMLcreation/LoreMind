import { Component, EventEmitter, Input, OnChanges, Output, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { LucideAngularModule, Compass, Plus } from 'lucide-angular';
import { Observable } from 'rxjs';

import { Chapter, Scene } from '../../../services/campaign.model';
import { GuidedSkeletonService } from '../../../services/guided-skeleton.service';
import { ConfirmDialogService } from '../../../shared/confirm-dialog/confirm-dialog.service';
import { GuidedMethod, GuidedRole } from '../guided-method.model';
import { GUIDED_METHODS } from '../guided-methods';
import { RoleRow, freeScenes, methodOf, roleRows } from '../guided-roles';

/**
 * La méthode guidée d'un chapitre, après sa création (vue du chapitre) : chaque temps de la
 * méthode, pourquoi il compte, et la scène qui le tient. Un temps sans scène se crée d'un
 * clic ou se confie à une scène existante.
 *
 * Chapitre sans méthode : propose d'en suivre une. Rien n'est réécrit : la méthode se pose
 * par-dessus les scènes déjà écrites, et le MJ dit laquelle tient quel rôle.
 */
@Component({
  selector: 'app-guided-structure',
  imports: [RouterLink, TranslatePipe, LucideAngularModule],
  templateUrl: './guided-structure.component.html',
  styleUrls: ['./guided-structure.component.scss']
})
export class GuidedStructureComponent implements OnChanges {
  readonly Compass = Compass;
  readonly Plus = Plus;
  readonly methods = GUIDED_METHODS;

  private readonly guided = inject(GuidedSkeletonService);
  private readonly confirmDialog = inject(ConfirmDialogService);
  private readonly translate = inject(TranslateService);

  @Input({ required: true }) campaignId = '';
  @Input({ required: true }) arcId = '';
  @Input({ required: true }) chapter!: Chapter;
  /** Scènes du chapitre (l'ordre n'importe pas : elles sont rangées par rôle). */
  @Input() scenes: Scene[] = [];
  /** Méthode conseillée par la relecture (`?method=`) : la liste s'ouvre dessus. */
  @Input() suggested: string | null = null;
  /** Méthode, rôle ou scène modifiés : le parent recharge le chapitre et l'arbre. */
  @Output() changed = new EventEmitter<void>();

  method: GuidedMethod | null = null;
  rows: RoleRow[] = [];
  free: Scene[] = [];
  /** La liste des méthodes est dépliée (chapitre sans méthode). */
  choosing = false;
  busy = false;
  error = false;

  ngOnChanges(): void {
    this.method = methodOf(this.chapter);
    this.rows = this.method ? roleRows(this.method, this.scenes) : [];
    this.free = freeScenes(this.scenes);
    if (!this.chapter.guidedMethod && this.suggested && this.methods.some(m => m.id === this.suggested)) {
      this.choosing = true;
    }
  }

  /** Clé i18n de la méthode suivie. */
  k(path: string): string {
    return `guided.${this.method?.i18nKey}.${path}`;
  }

  get heldCount(): number {
    return this.rows.filter(r => !!r.scene).length;
  }

  sceneLink(scene: Scene): string[] {
    return ['/campaigns', this.campaignId, 'arcs', this.arcId, 'chapters', this.chapter.id ?? '', 'scenes', scene.id ?? ''];
  }

  apply(method: GuidedMethod): void {
    this.run(this.guided.setChapterMethod(this.chapter.id ?? '', method.id));
  }

  async detach(): Promise<void> {
    const ok = await this.confirmDialog.confirm({
      title: this.translate.instant('guided.structure.detachTitle'),
      message: this.translate.instant('guided.structure.detachMessage'),
      confirmLabel: this.translate.instant('guided.structure.detach')
    });
    if (ok) this.run(this.guided.setChapterMethod(this.chapter.id ?? '', null));
  }

  /** Crée la scène du rôle, nommée et typée comme la méthode le propose. */
  createScene(role: GuidedRole): void {
    const name = this.translate.instant(this.k(`defaults.${role.id}.name`)) as string;
    this.run(this.guided.createRoleScene(this.chapter.id ?? '', name, role.type, role.id));
  }

  /** Confie le rôle à une scène existante choisie dans la liste. */
  assign(role: GuidedRole, select: HTMLSelectElement): void {
    const sceneId = select.value;
    select.value = '';
    if (sceneId) this.run(this.guided.setSceneRole(sceneId, role.id));
  }

  unassign(scene: Scene): void {
    this.run(this.guided.setSceneRole(scene.id ?? '', null));
  }

  private run(request: Observable<unknown>): void {
    if (this.busy) return;
    this.busy = true;
    this.error = false;
    request.subscribe({
      next: () => {
        this.busy = false;
        this.choosing = false;
        this.changed.emit();
      },
      error: () => {
        this.busy = false;
        this.error = true;
      }
    });
  }
}
