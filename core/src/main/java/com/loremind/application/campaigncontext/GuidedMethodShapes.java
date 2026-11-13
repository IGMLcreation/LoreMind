package com.loremind.application.campaigncontext;

import java.util.List;
import java.util.Map;

/**
 * Forme des méthodes guidées que la relecture sait juger : pour chaque méthode, ses rôles
 * dans l'ordre. Les méthodes elles-mêmes (questions, textes) sont décrites côté front
 * ({@code web/src/app/campaigns/guided/methods}) ; seule cette liste est répétée ici, et le
 * test front {@code guided-methods.spec.ts} vérifie que les deux côtés disent la même chose.
 *
 * <p>Une méthode absente de cette table reste utilisable : la relecture ne dit simplement
 * rien de propre à elle.</p>
 */
final class GuidedMethodShapes {

    static final String FIVE_ROOM = "five-room";
    static final String INVESTIGATION = "investigation";
    static final String VILLAIN_PLAN = "villain-plan";

    /** Donjon en 5 salles : l'épreuve, qui ne se règle pas à l'épée. */
    static final String FIVE_ROOM_TRIAL = "room2";
    /** Enquête en nœuds : la conclusion, que trois pistes doivent atteindre. */
    static final String INVESTIGATION_CONCLUSION = "conclusion";

    private static final Map<String, List<String>> ROLES = Map.of(
            FIVE_ROOM, List.of("room1", "room2", "room3", "room4", "room5"),
            INVESTIGATION, List.of("hook", "node1", "node2", "node3", "conclusion", "proactive"),
            VILLAIN_PLAN, List.of("step1", "step2", "step3", "step4", "step5", "step6"));

    private GuidedMethodShapes() {
    }

    /** Rôles de la méthode, dans l'ordre ; liste vide si la méthode est absente ou inconnue. */
    static List<String> rolesOf(String method) {
        return method == null ? List.of() : ROLES.getOrDefault(method, List.of());
    }
}
