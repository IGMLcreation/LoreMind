package com.loremind.application.campaigncontext;

import com.loremind.domain.campaigncontext.structure.Arc;
import com.loremind.domain.campaigncontext.structure.ArcType;

import java.util.List;

/**
 * Arc « implicite » : le seul arc visible de la campagne, linéaire, vide de texte et encore à
 * son nom d'office. L'auteur ne l'a pas créé (il vient d'une scène ajoutée rapidement ou
 * d'une méthode guidée) : l'interface ne le lui montre pas comme un arc, et la relecture ne
 * doit donc ni lui réclamer des enjeux, ni le citer par son nom.
 *
 * <p>Miroir de {@code implicitArc} côté front ({@code web/src/app/campaigns/flat-structure.ts}) ;
 * le test front {@code flat-structure.spec.ts} vérifie que les deux côtés connaissent les
 * mêmes noms d'office.</p>
 */
public final class ImplicitArc {

    /** Noms donnés à l'arc créé d'office, dans chaque langue de l'interface. */
    public static final List<String> DEFAULT_NAMES = List.of("Arc principal", "Main arc");

    private ImplicitArc() {
    }

    static boolean is(Arc arc, List<Arc> campaignArcs) {
        long visible = campaignArcs.stream().filter(a -> a.getType() != ArcType.SYSTEM).count();
        return visible == 1
                && arc.getType() != ArcType.SYSTEM && arc.getType() != ArcType.HUB
                && isDefaultName(arc.getName())
                && isBare(arc);
    }

    /** L'arc porte-t-il encore le nom qu'on lui a donné d'office ? (le livret PDF applique la même règle) */
    public static boolean isDefaultName(String name) {
        return name != null && DEFAULT_NAMES.contains(name.trim());
    }

    /** Aucun contenu d'écriture dans l'arc (son nom ne compte pas). */
    private static boolean isBare(Arc arc) {
        return allBlank(arc.getDescription(), arc.getThemes(), arc.getStakes(), arc.getRewards(),
                arc.getResolution(), arc.getGmNotes(), arc.getHiddenTruth(), arc.getHooks())
                && (arc.getIllustrationImageIds() == null || arc.getIllustrationImageIds().isEmpty());
    }

    private static boolean allBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) return false;
        }
        return true;
    }
}
