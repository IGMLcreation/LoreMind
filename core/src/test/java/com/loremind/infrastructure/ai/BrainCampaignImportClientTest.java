package com.loremind.infrastructure.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.loremind.domain.campaigncontext.generation.CampaignImportProgress;
import com.loremind.domain.campaigncontext.generation.CampaignImportProposal;
import com.loremind.domain.campaigncontext.ports.exceptions.CampaignImportException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests unitaires PURS (JUnit 5, sans Spring ni réseau) pour {@link BrainCampaignImportClient}.
 * <p>
 * NB : contrairement à la consigne initiale, ce client est entièrement WebClient + SSE
 * (POST /import/campaign/stream) — il n'y a PAS de RestTemplate ni d'appel one-shot.
 * On injecte donc un WebClient.Builder dont l'ExchangeFunction renvoie un corps SSE
 * canned (ou échoue), ce qui couvre {@code handleEvent} et tous les helpers de parsing.
 */
// S125 : faux positif — commentaires explicatifs (prose), pas de code mort.
@SuppressWarnings("java:S125")
class BrainCampaignImportClientTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** Construit un client dont le WebClient renvoie le corps SSE fourni. */
    private BrainCampaignImportClient clientReturning(String sseBody) {
        ExchangeFunction ef = req -> Mono.just(
                ClientResponse.create(HttpStatus.OK)
                        .header(HttpHeaders.CONTENT_TYPE, MediaType.TEXT_EVENT_STREAM_VALUE)
                        .body(sseBody)
                        .build());
        WebClient.Builder builder = WebClient.builder().exchangeFunction(ef);
        return new BrainCampaignImportClient(builder, MAPPER, "http://brain", 30, "/import/campaign/stream");
    }

    /** Construit un client dont le transport échoue immédiatement (Mono.error). */
    private BrainCampaignImportClient clientFailingWith(Throwable boom) {
        ExchangeFunction ef = req -> Mono.error(boom);
        WebClient.Builder builder = WebClient.builder().exchangeFunction(ef);
        return new BrainCampaignImportClient(builder, MAPPER, "http://brain", 30, "/import/campaign/stream");
    }

    /** Collecteur mutable réunissant tous les callbacks de l'import streamé. */
    private static final class Collector {
        final List<CampaignImportProgress> progresses = new ArrayList<>();
        final AtomicInteger heartbeats = new AtomicInteger(0);
        final List<String> statuses = new ArrayList<>();
        final AtomicReference<CampaignImportProposal> done = new AtomicReference<>();
        final AtomicReference<Throwable> error = new AtomicReference<>();

        void invoke(BrainCampaignImportClient client) {
            invoke(client, "campaign.pdf");
        }

        void invoke(BrainCampaignImportClient client, String filename) {
            client.importCampaignStreaming(
                    new byte[]{1, 2, 3},
                    filename,
                    progresses::add,
                    heartbeats::incrementAndGet,
                    statuses::add,
                    done::set,
                    error::set);
        }
    }

    // ---------- flux nominal : start -> progress -> done --------------------

    /** Regroupe les artefacts d'un flux nominal (start -> progress -> done) partagés par les tests ci-dessous. */
    private record NominalStream(Collector collector, CampaignImportProgress start,
                                  CampaignImportProgress progress, CampaignImportProposal proposal) {
    }

    /** Arrange commun : SSE déclenchant start (page/ocr counts), progress (compteurs), puis done (arbre complet). */
    private NominalStream streamNominal() {
        String sse =
                "event:start\ndata:{\"total\":5,\"page_count\":12,\"ocr_page_count\":3}\n\n" +
                "event:progress\ndata:{\"current\":2,\"total\":5,\"arc_count\":1,\"chapter_count\":2,\"scene_count\":4,\"npc_count\":6}\n\n" +
                "event:done\ndata:" + doneJson() + "\n\n";
        Collector c = new Collector();
        c.invoke(clientReturning(sse));
        return new NominalStream(c, c.progresses.get(0), c.progresses.get(1), c.done.get());
    }

    @Test
    void streame_start_emet_les_compteurs_initiaux() {
        NominalStream r = streamNominal();

        // start : current=0, total=5, pageCount=12, ocrPageCount=3, reste 0.
        assertEquals(2, r.collector().progresses.size());
        assertEquals(0, r.start().current());
        assertEquals(5, r.start().total());
        assertEquals(12, r.start().pageCount());
        assertEquals(3, r.start().ocrPageCount());
    }

    @Test
    void streame_progress_propage_les_compteurs_agreges() {
        NominalStream r = streamNominal();

        // progress : compteurs propagés + pageCount/ocr mémorisés depuis start.
        assertEquals(2, r.progress().current());
        assertEquals(5, r.progress().total());
        assertEquals(12, r.progress().pageCount());
        assertEquals(3, r.progress().ocrPageCount());
        assertEquals(1, r.progress().arcCount());
        assertEquals(2, r.progress().chapterCount());
        assertEquals(4, r.progress().sceneCount());
        assertEquals(6, r.progress().npcCount());
    }

    @Test
    void streame_done_construit_l_arborescence_arcs_chapitres_scenes_et_rooms() {
        NominalStream r = streamNominal();

        // done : arbre désérialisé (arcs/chapters/scenes/rooms).
        assertNotNull(r.proposal());
        assertEquals(1, r.proposal().arcs().size());
        var arc = r.proposal().arcs().get(0);
        assertEquals("Acte I", arc.name());
        assertEquals("Mise en place", arc.description());
        assertEquals("LINEAR", arc.type());
        assertEquals(1, arc.chapters().size());
        var chapter = arc.chapters().get(0);
        assertEquals("Chapitre 1", chapter.name());
        assertEquals(1, chapter.scenes().size());
        var scene = chapter.scenes().get(0);
        assertEquals("L'auberge", scene.name());
        assertEquals("Lisez ceci", scene.playerNarration());
        assertEquals("Secret MJ", scene.gmNotes());
        assertEquals(1, scene.rooms().size());
        var room = scene.rooms().get(0);
        assertEquals("Cave", room.name());
        assertEquals("2 gobelins", room.enemies());
        assertEquals("50 po", room.loot());
    }

    @Test
    void streame_done_inclut_les_npcs_et_ne_signale_aucune_erreur() {
        NominalStream r = streamNominal();

        // done : npcs désérialisés.
        assertEquals(1, r.proposal().npcs().size());
        assertEquals("Thorin", r.proposal().npcs().get(0).name());
        assertEquals("Nain bougon", r.proposal().npcs().get(0).description());

        assertNull(r.collector().error.get(), "aucune erreur sur un flux terminé par done");
    }

    private static String doneJson() {
        return """
                {\
                "arcs":[{\
                  "name":"Acte I","description":"Mise en place","type":"LINEAR",\
                  "chapters":[{\
                    "name":"Chapitre 1","description":"intro",\
                    "scenes":[{\
                      "name":"L'auberge","description":"tendue",\
                      "player_narration":"Lisez ceci","gm_notes":"Secret MJ",\
                      "rooms":[{"name":"Cave","description":"sombre","enemies":"2 gobelins","loot":"50 po"}]\
                    }]\
                  }]\
                }],\
                "npcs":[{"name":"Thorin","description":"Nain bougon"}]\
                }""";
    }

    // ---------- events simples : heartbeat / status / chunk_failed / extracting

    @Test
    void event_heartbeat_propage_le_keepalive() {
        String sse =
                "event:heartbeat\ndata:\n\n" +
                "event:heartbeat\ndata:\n\n" +
                "event:done\ndata:" + emptyDoneJson() + "\n\n";
        Collector c = new Collector();
        c.invoke(clientReturning(sse));

        assertEquals(2, c.heartbeats.get());
        assertNotNull(c.done.get());
    }

    @Test
    void event_status_relaie_le_message_lisible() {
        String sse =
                "event:status\ndata:{\"message\":\"Fournisseur saturé, nouvelle tentative\"}\n\n" +
                "event:done\ndata:" + emptyDoneJson() + "\n\n";
        Collector c = new Collector();
        c.invoke(clientReturning(sse));

        assertEquals(1, c.statuses.size());
        assertEquals("Fournisseur saturé, nouvelle tentative", c.statuses.get(0));
    }

    @ParameterizedTest
    @MethodSource("statusExtractionCases")
    void event_sans_message_structure_relaie_le_statut_attendu(String eventBlock, String expectedStatus) {
        String sse = eventBlock + "event:done\ndata:" + emptyDoneJson() + "\n\n";
        Collector c = new Collector();
        c.invoke(clientReturning(sse));

        assertEquals(expectedStatus, c.statuses.get(0));
    }

    private static Stream<Arguments> statusExtractionCases() {
        return Stream.of(
                // readMessage : pas de champ "message" -> renvoie la data brute.
                Arguments.of("event:status\ndata:texte-brut\n\n", "texte-brut"),
                Arguments.of("event:chunk_failed\ndata:{\"current\":3,\"total\":10,\"message\":\"timeout LLM\"}\n\n",
                        "Morceau 3/10 ignoré : timeout LLM"),
                // Branche msg.isEmpty() -> suffixe "." au lieu de " : <msg>".
                Arguments.of("event:chunk_failed\ndata:{\"current\":1,\"total\":4}\n\n", "Morceau 1/4 ignoré."),
                // data non-JSON -> readJson renvoie null -> current/total à 0, suffixe ".".
                Arguments.of("event:chunk_failed\ndata:pas-du-json\n\n", "Morceau 0/0 ignoré."));
    }

    @Test
    void event_extracting_emet_un_progress_neutre() {
        String sse =
                "event:extracting\ndata:\n\n" +
                "event:done\ndata:" + emptyDoneJson() + "\n\n";
        Collector c = new Collector();
        c.invoke(clientReturning(sse));

        assertEquals(1, c.progresses.size());
        CampaignImportProgress p = c.progresses.get(0);
        assertEquals(0, p.current());
        assertEquals(0, p.total());
        assertEquals(0, p.pageCount());
        assertEquals(0, p.npcCount());
    }

    private static String emptyDoneJson() {
        return "{\"arcs\":[],\"npcs\":[]}";
    }

    // ---------- event error (terminal) -------------------------------------

    @Test
    void event_error_appelle_onError_et_n_appelle_pas_onDone() {
        String sse = """
                event:start
                data:{"total":2,"page_count":1,"ocr_page_count":0}

                event:error
                data:{"message":"PDF illisible"}

                """;
        Collector c = new Collector();
        c.invoke(clientReturning(sse));

        assertNotNull(c.error.get());
        assertInstanceOf(CampaignImportException.class, c.error.get());
        assertTrue(c.error.get().getMessage().contains("PDF illisible"));
        assertNull(c.done.get(), "onDone non appelé après un error terminal");
    }

    @Test
    void event_error_sans_message_relaie_data_brut() {
        String sse = "event:error\ndata:erreur-brute\n\n";
        Collector c = new Collector();
        c.invoke(clientReturning(sse));

        assertNotNull(c.error.get());
        assertTrue(c.error.get().getMessage().contains("erreur-brute"));
    }

    // ---------- branches de robustesse du parsing --------------------------

    @Test
    void event_inconnu_avec_data_non_json_est_ignore() {
        // event non géré + data non-JSON -> readJson null -> return sans effet ;
        // flux clos sans done -> branche d'interruption (onError).
        String sse = "event:mystere\ndata:pas-du-json\n\n";
        Collector c = new Collector();
        c.invoke(clientReturning(sse));

        assertTrue(c.progresses.isEmpty());
        assertTrue(c.statuses.isEmpty());
        assertNull(c.done.get());
        assertNotNull(c.error.get(), "flux interrompu sans done/error -> onError");
    }

    @Test
    void start_avec_champs_absents_utilise_les_valeurs_par_defaut() {
        // JSON valide mais sans page_count/ocr/total -> path().asInt() == 0.
        String sse =
                "event:start\ndata:{}\n\n" +
                "event:done\ndata:" + emptyDoneJson() + "\n\n";
        Collector c = new Collector();
        c.invoke(clientReturning(sse));

        CampaignImportProgress p = c.progresses.get(0);
        assertEquals(0, p.total());
        assertEquals(0, p.pageCount());
        assertEquals(0, p.ocrPageCount());
    }

    @Test
    void done_avec_arbre_vide_donne_une_proposition_vide() {
        // Couvre toArcs/toNpcs sur des tableaux vides + text() sur champs absents.
        String sse = "event:done\ndata:" + emptyDoneJson() + "\n\n";
        Collector c = new Collector();
        c.invoke(clientReturning(sse));

        assertNotNull(c.done.get());
        assertTrue(c.done.get().arcs().isEmpty());
        assertTrue(c.done.get().npcs().isEmpty());
    }

    @Test
    void done_avec_arc_sans_chapitres_et_npc_sans_description() {
        // toChapters sur noeud absent (path -> MissingNode, non-array) -> liste vide ;
        // text() sur "description" absent -> "".
        String sse = """
                event:done
                data:{"arcs":[{"name":"Solo"}],"npcs":[{"name":"Anon"}]}

                """;
        Collector c = new Collector();
        c.invoke(clientReturning(sse));

        var proposal = c.done.get();
        assertNotNull(proposal);
        var arc = proposal.arcs().get(0);
        assertEquals("Solo", arc.name());
        assertEquals("", arc.description());
        assertEquals("", arc.type());
        assertTrue(arc.chapters().isEmpty());
        assertEquals("Anon", proposal.npcs().get(0).name());
        assertEquals("", proposal.npcs().get(0).description());
    }

    @Test
    void done_avec_champ_explicitement_null_donne_chaine_vide() {
        // text() : valeur JSON null -> "" (branche v.isNull()).
        String sse = """
                event:done
                data:{"arcs":[{"name":null,"description":"d"}],"npcs":[]}

                """;
        Collector c = new Collector();
        c.invoke(clientReturning(sse));

        assertEquals("", c.done.get().arcs().get(0).name());
        assertEquals("d", c.done.get().arcs().get(0).description());
    }

    // ---------- fin de flux sans terminaison -------------------------------

    @Test
    void flux_clos_sans_done_ni_error_appelle_onError() {
        // terminated reste false -> branche "Le flux d'import s'est interrompu...".
        String sse = "event:progress\ndata:{\"current\":1,\"total\":3}\n\n";
        Collector c = new Collector();
        c.invoke(clientReturning(sse));

        assertNull(c.done.get());
        assertNotNull(c.error.get());
        assertInstanceOf(CampaignImportException.class, c.error.get());
        assertTrue(c.error.get().getMessage().contains("interrompu"));
    }

    // ---------- filet : campagne découpée avant les passes de l'IA ----------

    private static final String EXTRACTED = "event:extracted\ndata:{\"arcs\":[{\"name\":\"Aventure principale\","
            + "\"type\":\"LINEAR\",\"chapters\":[{\"name\":\"La crypte\",\"scenes\":[{\"name\":\"Entrée\","
            + "\"description\":\"Une grille.\",\"gm_notes\":\"Texte du livre.\",\"rooms\":[]}]}]}],"
            + "\"npcs\":[],\"split_method\":\"bookmarks\"}\n\n";

    @Test
    void erreur_du_brain_apres_le_decoupage_livre_la_campagne_avec_le_texte_du_livre() {
        String sse = EXTRACTED + "event:error\ndata:{\"message\":\"fournisseur en panne\"}\n\n";
        Collector c = new Collector();
        c.invoke(clientReturning(sse));

        assertNull(c.error.get(), "le découpage est livré : pas d'erreur");
        assertNotNull(c.done.get());
        var scene = c.done.get().arcs().get(0).chapters().get(0).scenes().get(0);
        assertEquals("Entrée", scene.name());
        assertEquals("Texte du livre.", scene.gmNotes());
        assertTrue(c.done.get().npcs().isEmpty());
        // Le compte rendu dit que l'IA n'a pas abouti, et d'où vient le découpage.
        assertTrue(c.done.get().outcome().aiInterrupted());
        assertEquals("bookmarks", c.done.get().outcome().splitMethod());
    }

    @Test
    void done_porte_le_compte_rendu_de_l_import_par_la_structure() {
        String sse = EXTRACTED + "event:done\ndata:{\"arcs\":[{\"name\":\"Solo\"}],\"npcs\":[],"
                + "\"split_method\":\"headings\",\"source_language\":\"en\",\"untranslated\":4,\"skipped\":2}\n\n";
        Collector c = new Collector();
        c.invoke(clientReturning(sse));

        var outcome = c.done.get().outcome();
        assertEquals("headings", outcome.splitMethod());
        assertEquals("en", outcome.sourceLanguage());
        assertEquals(4, outcome.untranslated());
        assertEquals(2, outcome.skippedAids());
        assertFalse(outcome.aiInterrupted());
    }

    @Test
    void done_sans_methode_de_decoupage_n_a_pas_de_compte_rendu() {
        // Découpage par l'IA (PDF sans structure) : rien à signaler à la revue.
        String sse = "event:done\ndata:" + doneJson() + "\n\n";
        Collector c = new Collector();
        c.invoke(clientReturning(sse));

        assertNull(c.done.get().outcome());
    }

    @Test
    void flux_coupe_apres_le_decoupage_livre_la_campagne_avec_le_texte_du_livre() {
        String sse = EXTRACTED + "event:progress\ndata:{\"current\":1,\"total\":3}\n\n";
        Collector c = new Collector();
        c.invoke(clientReturning(sse));

        assertNull(c.error.get());
        assertNotNull(c.done.get());
        assertEquals("La crypte", c.done.get().arcs().get(0).chapters().get(0).name());
    }

    @Test
    void done_remplace_le_decoupage_par_la_campagne_complete() {
        String sse = EXTRACTED + "event:done\ndata:" + doneJson() + "\n\n";
        Collector c = new Collector();
        c.invoke(clientReturning(sse));

        assertNull(c.error.get());
        assertEquals("Acte I", c.done.get().arcs().get(0).name());
        assertEquals(1, c.done.get().npcs().size());
    }

    @Test
    void decoupage_vide_ne_sert_pas_de_filet() {
        String sse = "event:extracted\ndata:{\"arcs\":[],\"npcs\":[]}\n\n"
                + "event:error\ndata:{\"message\":\"rien à livrer\"}\n\n";
        Collector c = new Collector();
        c.invoke(clientReturning(sse));

        assertNull(c.done.get());
        assertNotNull(c.error.get());
        assertTrue(c.error.get().getMessage().contains("rien à livrer"));
    }

    // ---------- erreur de transport ----------------------------------------

    @Test
    void erreur_transport_traduite_en_CampaignImportException() {
        // Mono.error -> blockLast lève -> branche catch, expose type + message de la cause.
        Collector c = new Collector();
        c.invoke(clientFailingWith(new RuntimeException("connexion coupée")));

        assertNotNull(c.error.get());
        assertInstanceOf(CampaignImportException.class, c.error.get());
        assertTrue(c.error.get().getMessage().contains("streaming d'import"));
        assertTrue(c.error.get().getMessage().contains("connexion coupée"));
        assertNull(c.done.get());
    }

    @Test
    void erreur_transport_sans_message_reste_geree() {
        // Cause sans message -> branche getMessage() == null (pas de " — ...").
        Collector c = new Collector();
        c.invoke(clientFailingWith(new RuntimeException()));

        assertNotNull(c.error.get());
        assertInstanceOf(CampaignImportException.class, c.error.get());
        assertTrue(c.error.get().getMessage().contains("streaming d'import"));
    }

    @Test
    void erreur_transport_apres_event_error_ne_double_pas_le_callback() {
        // error terminal puis le flux se clôt : terminated[0]==true -> pas de second onError.
        // (vérifie que le callback n'est appelé qu'une fois via le message attendu.)
        String sse = "event:error\ndata:{\"message\":\"stop\"}\n\n";
        Collector c = new Collector();
        c.invoke(clientReturning(sse));

        assertNotNull(c.error.get());
        assertTrue(c.error.get().getMessage().contains("stop"));
        assertFalse(c.error.get().getMessage().contains("interrompu"));
    }

    // ---------- nom de fichier ---------------------------------------------

    @Test
    void filename_null_ou_blanc_est_accepte() {
        // Couvre la branche de repli "campaign.pdf" dans filePart + part().filename().
        String sse = "event:done\ndata:" + emptyDoneJson() + "\n\n";
        Collector c1 = new Collector();
        c1.invoke(clientReturning(sse), null);
        assertNotNull(c1.done.get());

        Collector c2 = new Collector();
        c2.invoke(clientReturning(sse), "   ");
        assertNotNull(c2.done.get());

        Collector c3 = new Collector();
        c3.invoke(clientReturning(sse), "mon-livre.pdf");
        assertNotNull(c3.done.get());
    }
}
