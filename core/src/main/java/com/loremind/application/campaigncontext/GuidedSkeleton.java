package com.loremind.application.campaigncontext;

import com.loremind.domain.campaigncontext.structure.LinkType;
import com.loremind.domain.campaigncontext.structure.SceneType;

import java.util.List;

/**
 * Squelette d'aventure produit par une méthode guidée (Mentor d'écriture, phase M3 —
 * voir docs/conception-mentor-ecriture.md) : un chapitre et ses scènes, rédigés par le MJ
 * question par question. Générique : chaque méthode (Donjon en 5 salles, puis M5) construit
 * ce même squelette côté front ; le Core se contente de le persister d'un bloc.
 *
 * <p>Placement en chapitre : soit {@code arcId} (arc LINÉAIRE existant de la campagne, le
 * chapitre est ajouté à la suite), soit {@code newArcName} (nouvel arc linéaire créé à la
 * suite). Exactement l'un des deux.</p>
 *
 * <p>Placement en quête ({@code asQuest}) : l'aventure devient une quête, rangée dans l'arc
 * de quêtes {@code arcId} (arc HUB), ou libre si {@code arcId} est absent. Le texte du
 * chapitre va sur la quête ; ses scènes vont dans le chapitre-conteneur de la quête, qui
 * garde la méthode.</p>
 *
 * @param arcId            arc existant où ajouter le chapitre, ou {@code null}
 * @param newArcName       nom du nouvel arc à créer, ou {@code null}
 * @param chapter          le chapitre (nom obligatoire)
 * @param scenes           les scènes, dans l'ordre (au moins une avec un nom)
 * @param linkSequentially relier chaque scène à la suivante par une sortie
 * @param linkLabel        libellé de ces sorties (rédigé dans la langue du MJ par le front)
 * @param links            liens explicites entre scènes (indices dans {@code scenes}), ou {@code null} :
 *                         une enquête en nœuds relie ses pistes en réseau, pas en chaîne
 * @param clock            horloge à créer dans chaque partie de la campagne (plan du méchant), ou {@code null}
 * @param method           identifiant de la méthode suivie (« five-room »…), gardé sur le chapitre, ou {@code null}
 * @param asQuest          {@code true} : créer une quête plutôt qu'un chapitre
 * @param intoChapterId    chapitre VIDE de {@code arcId} à remplir au lieu d'en créer un (campagne « à plat » :
 *                         son chapitre créé d'office) ; ignoré s'il a déjà des scènes ou n'est pas dans l'arc
 */
public record GuidedSkeleton(
        String arcId,
        String newArcName,
        ChapterSpec chapter,
        List<SceneSpec> scenes,
        boolean linkSequentially,
        String linkLabel,
        List<LinkSpec> links,
        ClockSpec clock,
        String method,
        Boolean asQuest,
        String intoChapterId
) {

    /** Squelette rangé dans un nouveau chapitre (ni quête, ni chapitre vide à remplir). */
    public GuidedSkeleton(String arcId, String newArcName, ChapterSpec chapter, List<SceneSpec> scenes,
                          boolean linkSequentially, String linkLabel, List<LinkSpec> links, ClockSpec clock,
                          String method) {
        this(arcId, newArcName, chapter, scenes, linkSequentially, linkLabel, links, clock, method, null, null);
    }

    /** Squelette sans méthode nommée (appels antérieurs à la mémorisation de la méthode). */
    public GuidedSkeleton(String arcId, String newArcName, ChapterSpec chapter, List<SceneSpec> scenes,
                          boolean linkSequentially, String linkLabel, List<LinkSpec> links, ClockSpec clock) {
        this(arcId, newArcName, chapter, scenes, linkSequentially, linkLabel, links, clock, null, null, null);
    }

    /** Squelette sans liens explicites ni horloge (Donjon en 5 salles). */
    public GuidedSkeleton(String arcId, String newArcName, ChapterSpec chapter, List<SceneSpec> scenes,
                          boolean linkSequentially, String linkLabel) {
        this(arcId, newArcName, chapter, scenes, linkSequentially, linkLabel, null, null, null, null, null);
    }

    /** @param gmNotes notes réservées au MJ (vérité cachée d'une enquête, plan complet du méchant) */
    public record ChapterSpec(String name, String description, String playerObjectives, String narrativeStakes,
                              String gmNotes) {
        public ChapterSpec(String name, String description, String playerObjectives, String narrativeStakes) {
            this(name, description, playerObjectives, narrativeStakes, null);
        }
    }

    /**
     * Lien d'une scène vers une autre, par position dans {@code scenes}.
     *
     * @param from  index de la scène de départ
     * @param to    index de la scène d'arrivée
     * @param label libellé du lien (langue du MJ)
     * @param kind  nature du lien (sortie, piste, indice) ; {@code null} = sortie
     */
    public record LinkSpec(int from, int to, String label, LinkType kind) {
    }

    /**
     * Horloge de progression à créer dans chaque partie (Playthrough) de la campagne.
     *
     * @param name        nom de l'horloge
     * @param description ce qui arrive quand elle est pleine
     * @param segments    nombre de segments (une étape du plan = un segment)
     */
    public record ClockSpec(String name, String description, int segments) {
    }

    /** @param role rôle de la scène dans la méthode (« room3 », « conclusion »…), ou {@code null} */
    public record SceneSpec(
            String name, String description, SceneType type, String location,
            String choicesConsequences, String gmSecretNotes, String enemies, String role) {
        public SceneSpec(String name, String description, SceneType type, String location,
                         String choicesConsequences, String gmSecretNotes, String enemies) {
            this(name, description, type, location, choicesConsequences, gmSecretNotes, enemies, null);
        }
    }

    /**
     * Ce qui a été créé, pour que le front ouvre directement le chapitre.
     *
     * @param clocks  nombre d'horloges créées (une par partie de la campagne)
     * @param questId quête créée (placement en quête), ou {@code null} ; {@code arcId} et
     *                {@code chapterId} désignent alors son chapitre-conteneur
     */
    public record Result(String arcId, String chapterId, List<String> sceneIds, int clocks, String questId) {
        public Result(String arcId, String chapterId, List<String> sceneIds, int clocks) {
            this(arcId, chapterId, sceneIds, clocks, null);
        }

        public Result(String arcId, String chapterId, List<String> sceneIds) {
            this(arcId, chapterId, sceneIds, 0, null);
        }
    }
}
