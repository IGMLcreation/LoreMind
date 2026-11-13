package com.loremind.infrastructure.transfer.pdf;

import com.loremind.infrastructure.transfer.pdf.PdfMentions.Entity;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Reperage des fiches citees dans le texte : ce qui est annote, et surtout ce qui ne l'est pas. */
class PdfMentionsTest {

    private static final Entity MAELIS = new Entity("npc-1", "Maëlis la Discrète", true);
    private static final Entity BERTOUL = new Entity("npc-2", "Bertoul le colporteur", true);
    private static final Entity MASTER = new Entity("npc-3", "Le Maître de Jais", true);
    private static final Entity HENCHMAN = new Entity("enemy-7", "Sbire des masques de suie", false);
    private static final List<Entity> CAST = List.of(MAELIS, BERTOUL, MASTER, HENCHMAN);

    private static String link(List<Entity> entities, boolean shortNames, List<String> loreTitles, String html) {
        StringBuilder body = new StringBuilder(html);
        PdfMentions.of(entities, loreTitles, shortNames, body).linkInto(body);
        return body.toString();
    }

    private static String link(String html) {
        return link(CAST, false, List.of(), html);
    }

    private static String ref(String anchor, String text) {
        return "<a class=\"xref\" href=\"#" + anchor + "\">" + text + "</a> <a class=\"pref\" href=\"#" + anchor + "\"></a>";
    }

    @Test
    void fullName_isLinkedOncePerScene_withItsPage() {
        String out = link("<div class=\"scene\" id=\"scene-1\"><div class=\"field\">Bertoul le colporteur a disparu. "
                + "On cherche Bertoul le colporteur partout.</div></div>"
                + "<div class=\"scene\" id=\"scene-2\"><p class=\"prose\">Bertoul le colporteur revient.</p></div>");
        assertEquals("<div class=\"scene\" id=\"scene-1\"><div class=\"field\">" + ref("npc-2", "Bertoul le colporteur")
                + " a disparu. On cherche Bertoul le colporteur partout.</div></div>"
                + "<div class=\"scene\" id=\"scene-2\"><p class=\"prose\">" + ref("npc-2", "Bertoul le colporteur")
                + " revient.</p></div>", out);
    }

    @Test
    void leadingArticle_isIgnored_soContractionsStillMatch() {
        String out = link("<p>Ne pas révéler le vrai nom du Maître de Jais.</p>");
        assertTrue(out.contains("nom du " + ref("npc-3", "Maître de Jais") + "."), out);
    }

    @Test
    void enemyNames_areCommonNouns_soTheInitialMayBeLowercase() {
        String out = link("<p>Un sbire des masques de suie surveille la porte.</p>");
        assertTrue(out.contains("Un " + ref("enemy-7", "sbire des masques de suie") + " surveille"), out);
        // Un PNJ est un nom propre : la casse doit etre exacte.
        assertFalse(link("<p>Une maëlis la discrète de passage.</p>").contains("xref"));
    }

    @Test
    void neverInsideAnotherWord_aCompound_aTitle_aLabel_orAnExistingLink() {
        List<Entity> cast = List.of(new Entity("npc-9", "Azathar", true));
        assertFalse(link(cast, false, List.of(), "<p>Les Azathariens et Jean-Azathar, puis Azathar-le-Grand.</p>").contains("xref"));
        assertFalse(link(cast, false, List.of(), "<h2 class=\"section-head\">Azathar</h2>").contains("xref"));
        assertFalse(link(cast, false, List.of(), "<div class=\"scene-head\">La chute d'Azathar</div>").contains("xref"));
        assertFalse(link(cast, false, List.of(), "<span class=\"field-label\">Azathar</span>").contains("class=\"xref\" href=\"#npc-9\">Azathar</a> <a"));
        String existing = "<a class=\"xref\" href=\"#scene-4\">Azathar</a>";
        assertEquals("<p>" + existing + "</p>", link(cast, false, List.of(), "<p>" + existing + "</p>"));
        // Elision et ponctuation sont de vraies frontieres de mot.
        assertTrue(link(cast, false, List.of(), "<p>L'ombre d'Azathar, dit-on.</p>").contains("d'" + ref("npc-9", "Azathar") + ","));
        // Le libelle en tete de ligne ne gene pas le premier mot du texte.
        assertTrue(link(cast, false, List.of(), "<div class=\"field\"><span class=\"field-label\">Secrets</span>Azathar ment.</div>")
                .contains("</span>" + ref("npc-9", "Azathar") + " ment."));
    }

    @Test
    void aSheet_doesNotCiteItself_butCitesTheOthers() {
        String out = link("<div class=\"card\" id=\"npc-2\"><div class=\"persona-name\">Bertoul le colporteur</div>"
                + "<div class=\"field\">Bertoul le colporteur craint Maëlis la Discrète.</div></div>");
        assertFalse(out.contains("href=\"#npc-2\""), out);
        assertTrue(out.contains("craint " + ref("npc-1", "Maëlis la Discrète") + "."), out);
    }

    @Test
    void theSheetName_isCitedWithoutItsParenthesisOrEpithet() {
        List<Entity> cast = List.of(new Entity("npc-1", "Imril (Capitaine de la Garde)", true),
                new Entity("npc-2", "Cylyria, Bourgmestre d'Azrak", true),
                new Entity("enemy-3", "Krogg, Goblin King", false),
                new Entity("npc-4", "Duloth Armitage (Le Boss du Crime)", true));
        String out = link(cast, false, List.of(), "<p>Imril salue Cylyria. Krogg rit ; Duloth Armitage paie.</p>");
        assertEquals("<p>" + ref("npc-1", "Imril") + " salue " + ref("npc-2", "Cylyria") + ". "
                + ref("enemy-3", "Krogg") + " rit ; " + ref("npc-4", "Duloth Armitage") + " paie.</p>", out);
    }

    @Test
    void sameNameOnAnNpcAndAnEnemy_isOnePerson_citedByTheNpcSheet() {
        List<Entity> cast = List.of(new Entity("npc-4", "Duloth Armitage (Le Boss du Crime)", true),
                new Entity("enemy-9", "Duloth Armitage", false));
        String out = link(cast, true, List.of(), "<p>Duloth Armitage attend. Plus tard, Duloth s'emporte.</p>"
                + "<div class=\"scene\" id=\"scene-2\"><p>Duloth revient.</p></div>");
        assertTrue(out.contains(ref("npc-4", "Duloth Armitage") + " attend."), out);
        assertTrue(out.contains(ref("npc-4", "Duloth") + " revient."), out);
        assertFalse(out.contains("#enemy-9"), out);
    }

    @Test
    void shortNames_skipALeadingTitle() {
        List<Entity> cast = List.of(new Entity("npc-1", "Sergent Halvrak Stonebrow", true),
                new Entity("npc-2", "Dame Ysolde", true));
        String out = link(cast, true, List.of(), "<p>Halvrak grogne ; le Sergent se tait, Ysolde aussi.</p>");
        assertTrue(out.contains(ref("npc-1", "Halvrak") + " grogne"), out);
        assertTrue(out.contains(ref("npc-2", "Ysolde") + " aussi"), out);
        assertFalse(out.contains(">Sergent</a>"), out);
    }

    @Test
    void homonyms_areLeftAlone() {
        List<Entity> cast = List.of(new Entity("npc-1", "Jean le Borgne", true), new Entity("npc-2", "Jean le borgne", true));
        assertFalse(link(cast, false, List.of(), "<p>Jean le Borgne entre.</p>").contains("xref"));
    }

    @Test
    void singleWordName_isLinkedOnlyIfItIsNeverACommonWordInTheBooklet() {
        List<Entity> cast = List.of(new Entity("npc-1", "Rose", true), new Entity("enemy-2", "Garde", false),
                new Entity("npc-3", "Azathar", true));
        String out = link(cast, false, List.of(), "<p>Rose cueille une rose. Garde un point fixe : le garde dort. Azathar veille.</p>");
        assertFalse(out.contains("#npc-1"), out);
        assertFalse(out.contains("#enemy-2"), out);
        assertTrue(out.contains(ref("npc-3", "Azathar") + " veille"), out);
    }

    @Test
    void shortNames_areOptional_andOnlyForAFirstNameThatBelongsToOneSheet() {
        String text = "<p>Maëlis ment. Bertoul sait. Le Maître attend, son maître aussi. Sbire !</p>";
        assertFalse(link(CAST, false, List.of(), text).contains("xref"), "sans l'option : noms complets seulement");

        String out = link(CAST, true, List.of(), text);
        assertTrue(out.contains(ref("npc-1", "Maëlis") + " ment."), out);
        assertTrue(out.contains(ref("npc-2", "Bertoul") + " sait."), out);
        assertFalse(out.contains("#npc-3"), "« Maître » est un titre, pas un nom court");
        assertFalse(out.contains("#enemy-7"), "pas de nom court pour un adversaire");
        // Le nom complet reste prioritaire sur le nom court.
        assertTrue(link(CAST, true, List.of(), "<p>Maëlis la Discrète observe.</p>")
                .contains(ref("npc-1", "Maëlis la Discrète") + " observe."));
    }

    @Test
    void shortNames_refuseSharedFirstNames_loreTitles_andCommonWords() {
        List<Entity> twins = List.of(new Entity("npc-1", "Jean le Borgne", true), new Entity("npc-2", "Jean le Jeune", true));
        String out = link(twins, true, List.of(), "<p>Jean entre. Jean le Jeune le suit.</p>");
        assertFalse(out.contains(">Jean</a>"), out);
        assertTrue(out.contains(ref("npc-2", "Jean le Jeune")), out);

        List<Entity> place = List.of(new Entity("npc-1", "Valfroide le Vieux", true));
        assertFalse(link(place, true, List.of("Valfroide"), "<p>Valfroide dort sous la neige.</p>").contains("xref"));
        assertTrue(link(place, true, List.of(), "<p>Valfroide dort.</p>").contains("xref"));

        List<Entity> noun = List.of(new Entity("npc-1", "Pierre le Sourd", true));
        assertFalse(link(noun, true, List.of(), "<p>Pierre lance une pierre.</p>").contains("xref"));
    }

    @Test
    void dropCap_doesNotTurnTheRestOfAWordIntoAName() {
        List<Entity> cast = List.of(new Entity("enemy-1", "Ombre du Guet", false));
        String out = link(cast, false, List.of(), "<p class=\"prose has-dropcap\"><span class=\"dropcap\">S</span>ombre du Guet, la ruelle.</p>");
        assertFalse(out.contains("xref"), out);
        assertTrue(link(cast, false, List.of(), "<p>Une ombre du Guet rôde.</p>").contains("xref"));
    }

    @Test
    void escapedNames_andTypographicVariants_match() {
        List<Entity> cast = List.of(new Entity("npc-1", "L'Œil & Fils", true), new Entity("npc-2", "Dame d'Argent", true));
        String out = link(cast, false, List.of(), "<p>Chez Œil &amp; Fils, la Dame d’Argent attend.</p>");
        assertTrue(out.contains(ref("npc-1", "Œil &amp; Fils")), out);
        assertTrue(out.contains(ref("npc-2", "Dame d’Argent")), out);
    }

    @Test
    void appearances_listTheScenesWhereASheetIsCited_evenAfterTheFirstMention() {
        StringBuilder body = new StringBuilder("<div class=\"scene\" id=\"scene-1\"><p>Bertoul le colporteur. Bertoul le colporteur.</p>"
                + "<div class=\"box combat\"><ul><li><a class=\"xref\" href=\"#enemy-7\">Sbire des masques de suie</a></li></ul>"
                + "Un sbire des masques de suie de plus.</div></div>"
                + "<div class=\"scene\" id=\"scene-2\"><p>Bertoul le colporteur.</p></div>"
                + "<div class=\"card\" id=\"npc-1\"><p>Bertoul le colporteur.</p></div>");
        Map<String, Set<String>> seen = PdfMentions.of(CAST, List.of(), false, body).linkInto(body);
        assertEquals(List.of("scene-1", "scene-2"), List.copyOf(seen.get("npc-2")));
        assertEquals(List.of("scene-1"), List.copyOf(seen.get("enemy-7")));
        // Deja renvoye par la liste des adversaires du combat : pas de second renvoi dans la scene.
        assertEquals(1, body.toString().split("href=\"#enemy-7\"", -1).length - 1);
    }

    @Test
    void appearances_alsoCoverChaptersAndQuests_andStopAtTheNextPart() {
        StringBuilder body = new StringBuilder("<h1 class=\"part\">Quêtes</h1>"
                + "<div class=\"chapter\"><div class=\"chapter-head\" id=\"quest-9\">Retrouver Bertoul le colporteur</div>"
                + "<div class=\"field\">Bertoul le colporteur a disparu.</div>"
                + "<div class=\"scene\" id=\"scene-3\"><p>Maëlis la Discrète guette.</p></div></div>"
                + "<h1 class=\"part\">PNJ</h1><div class=\"card\" id=\"npc-1\"><p>Elle connaît Bertoul le colporteur.</p></div>");
        Map<String, Set<String>> seen = PdfMentions.of(CAST, List.of(), false, body).linkInto(body);
        assertEquals(List.of("quest-9"), List.copyOf(seen.get("npc-2")), "une fiche de PNJ n'est pas une apparition");
        assertEquals(List.of("scene-3"), List.copyOf(seen.get("npc-1")));
    }

    @Test
    void readAloudText_countsAsAnAppearance_butGetsNoReference() {
        StringBuilder body = new StringBuilder("<div class=\"scene\" id=\"scene-1\">"
                + "<div class=\"box readaloud\"><div class=\"box-label\">À lire aux joueurs</div>Bertoul le colporteur vous salue.</div>"
                + "<div class=\"field\">Bertoul le colporteur ment.</div></div>");
        Map<String, Set<String>> seen = PdfMentions.of(CAST, List.of(), false, body).linkInto(body);
        assertTrue(body.toString().contains("</div>Bertoul le colporteur vous salue.</div>"), body.toString());
        assertTrue(body.toString().contains(ref("npc-2", "Bertoul le colporteur") + " ment."), body.toString());
        assertEquals(List.of("scene-1"), List.copyOf(seen.get("npc-2")));
    }

    @Test
    void nothingToCite_leavesTheBodyUntouched() {
        String html = "<p>Rien à signaler &amp; personne.</p>";
        assertEquals(html, link(List.of(), true, List.of(), html));
        assertEquals(html, link(List.of(new Entity("npc-1", "X", true), new Entity("npc-2", null, true)), true, List.of(), html));
    }
}
