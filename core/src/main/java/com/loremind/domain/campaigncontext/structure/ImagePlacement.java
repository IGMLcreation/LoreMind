package com.loremind.domain.campaigncontext.structure;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Placement d'une illustration dans le livret PDF, choisi par l'auteur pour une image DANS une
 * galerie donnée (celle d'un arc, d'un chapitre ou d'une quête) : la même image peut être placée
 * autrement ailleurs. Les galeries portent une carte « id d'image → nom du placement » ; une
 * image absente de la carte est en {@link #AUTO}.
 * <p>
 * Seul le thème « Parchemin » du livret en tient compte ; le thème classique l'ignore.
 */
public enum ImagePlacement {
    /** Règles du thème : la première image ouvre l'arc ou le chapitre, les autres vont dans le texte. */
    AUTO,
    /** Image encadrée dans le texte, jamais en ouverture. */
    IN_TEXT,
    /** Bandeau pleine largeur en ouverture. */
    BANNER,
    /** Planche pleine page, à fond perdu, en ouverture (l'image est recadrée au format de la page). */
    FULL_PAGE,
    /** Fondue dans le bas de la dernière page, si la place s'y prête ; sinon image encadrée en fin de texte. */
    FADE_BOTTOM,
    /** Bandeau d'ouverture à fond perdu en haut, bord inférieur fondu dans la page. */
    FADE_TOP;

    /** Placement nommé ; {@link #AUTO} pour une valeur absente ou inconnue (bundle plus récent, saisie libre). */
    public static ImagePlacement of(String name) {
        if (name == null || name.isBlank()) return AUTO;
        try {
            return valueOf(name.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return AUTO;
        }
    }

    /** Placement d'une image d'après la carte de sa galerie ({@link #AUTO} si elle n'y figure pas). */
    public static ImagePlacement of(Map<String, String> placements, String imageId) {
        return placements == null || imageId == null ? AUTO : of(placements.get(imageId));
    }

    /**
     * Carte nettoyée, telle qu'on la stocke : seulement des images de la galerie, des placements
     * connus, et rien pour {@link #AUTO} (c'est l'absence d'entrée). Ordre de la galerie.
     */
    public static Map<String, String> sanitize(Map<String, String> placements, Collection<String> imageIds) {
        Map<String, String> clean = new LinkedHashMap<>();
        if (placements == null || imageIds == null) return clean;
        for (String id : imageIds) {
            ImagePlacement placement = of(placements, id);
            if (placement != AUTO) clean.put(id, placement.name());
        }
        return clean;
    }
}
