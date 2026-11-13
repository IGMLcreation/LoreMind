package com.loremind.domain.campaigncontext.structure;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ImagePlacementTest {

    @Test
    void of_readsAName_andFallsBackToAutomatic() {
        assertEquals(ImagePlacement.FADE_BOTTOM, ImagePlacement.of("FADE_BOTTOM"));
        assertEquals(ImagePlacement.FULL_PAGE, ImagePlacement.of(" full_page "));
        assertEquals(ImagePlacement.AUTO, ImagePlacement.of((String) null));
        assertEquals(ImagePlacement.AUTO, ImagePlacement.of(""));
        assertEquals(ImagePlacement.AUTO, ImagePlacement.of("SIDEBAR"), "placement inconnu (bundle plus récent)");
    }

    @Test
    void of_readsThePlacementOfAnImageInItsGallery() {
        Map<String, String> placements = Map.of("7", "BANNER");
        assertEquals(ImagePlacement.BANNER, ImagePlacement.of(placements, "7"));
        assertEquals(ImagePlacement.AUTO, ImagePlacement.of(placements, "8"));
        assertEquals(ImagePlacement.AUTO, ImagePlacement.of(null, "7"));
        assertEquals(ImagePlacement.AUTO, ImagePlacement.of(placements, null));
    }

    @Test
    void sanitize_keepsOnlyGalleryImagesAndKnownNonAutomaticPlacements() {
        Map<String, String> raw = new LinkedHashMap<>();
        raw.put("9", "FADE_TOP");       // image retirée de la galerie
        raw.put("8", "in_text");        // casse libre
        raw.put("7", "AUTO");           // l'automatique ne se stocke pas
        raw.put("6", "N'IMPORTE QUOI"); // valeur inconnue
        raw.put("5", "FADE_BOTTOM");

        Map<String, String> clean = ImagePlacement.sanitize(raw, List.of("5", "6", "7", "8"));

        assertEquals(Map.of("5", "FADE_BOTTOM", "8", "IN_TEXT"), clean);
        assertEquals(List.of("5", "8"), List.copyOf(clean.keySet()), "ordre de la galerie");
        assertTrue(ImagePlacement.sanitize(null, List.of("5")).isEmpty());
        assertTrue(ImagePlacement.sanitize(raw, null).isEmpty());
    }
}
