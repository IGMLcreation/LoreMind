import { Component, EventEmitter, Input, Output } from '@angular/core';
import { TranslatePipe } from '@ngx-translate/core';
import { ImagePlacement } from '../../services/campaign.model';
import { ImageService } from '../../services/image.service';
import { IMAGE_PLACEMENTS, placementOf, withPlacement } from './image-placement';

/**
 * Choix du placement de chaque illustration d'une galerie dans le livret PDF (thème Parchemin) :
 * une ligne par image, vignette + menu. Posé sous `app-image-gallery` dans les écrans d'édition
 * d'un arc, d'un chapitre et d'une quête ; rien ne s'affiche tant que la galerie est vide.
 *
 * Usage :
 *   <app-image-placements [imageIds]="illustrationImageIds" [placements]="illustrationPlacements"
 *                         (placementsChange)="illustrationPlacements = $event"></app-image-placements>
 */
@Component({
  selector: 'app-image-placements',
  imports: [TranslatePipe],
  templateUrl: './image-placements.component.html',
  styleUrls: ['./image-placements.component.scss'],
})
export class ImagePlacementsComponent {
  readonly options = IMAGE_PLACEMENTS;

  /** Images de la galerie, dans son ordre. */
  @Input() imageIds: string[] = [];

  /** Placement choisi par image (absent = automatique). */
  @Input() placements: Record<string, ImagePlacement> = {};

  /** Émet la nouvelle carte quand l'utilisateur change un placement. */
  @Output() placementsChange = new EventEmitter<Record<string, ImagePlacement>>();

  constructor(private imageService: ImageService) {}

  urlFor(id: string): string {
    return this.imageService.contentUrl(id);
  }

  valueOf(id: string): ImagePlacement {
    return placementOf(this.placements, id);
  }

  onSelect(id: string, event: Event): void {
    const value = (event.target as HTMLSelectElement).value as ImagePlacement;
    this.placementsChange.emit(withPlacement(this.placements, id, value));
  }
}
