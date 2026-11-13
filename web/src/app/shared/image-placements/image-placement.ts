import { ImagePlacement } from '../../services/campaign.model';

/**
 * Placements proposés pour une illustration, dans l'ordre du menu. Miroir de l'énumération
 * `ImagePlacement` du core ; `AUTO` est l'absence de choix (rien n'est stocké pour lui).
 */
export const IMAGE_PLACEMENTS: readonly ImagePlacement[] = [
  'AUTO', 'IN_TEXT', 'BANNER', 'FULL_PAGE', 'FADE_TOP', 'FADE_BOTTOM',
];

/** Placement d'une image dans sa galerie (`AUTO` si rien n'a été choisi pour elle). */
export function placementOf(
  placements: Record<string, ImagePlacement> | null | undefined,
  imageId: string,
): ImagePlacement {
  return placements?.[imageId] ?? 'AUTO';
}

/** La carte avec ce placement pour cette image ; `AUTO` retire l'entrée. Ne modifie pas l'original. */
export function withPlacement(
  placements: Record<string, ImagePlacement> | null | undefined,
  imageId: string,
  placement: ImagePlacement,
): Record<string, ImagePlacement> {
  const next = { ...(placements ?? {}) };
  if (placement === 'AUTO') {
    delete next[imageId];
  } else {
    next[imageId] = placement;
  }
  return next;
}

/** La carte réduite aux images encore présentes dans la galerie (une image retirée perd son placement). */
export function prunePlacements(
  placements: Record<string, ImagePlacement> | null | undefined,
  imageIds: readonly string[],
): Record<string, ImagePlacement> {
  const kept: Record<string, ImagePlacement> = {};
  for (const id of imageIds) {
    const placement = placements?.[id];
    if (placement && placement !== 'AUTO') kept[id] = placement;
  }
  return kept;
}
