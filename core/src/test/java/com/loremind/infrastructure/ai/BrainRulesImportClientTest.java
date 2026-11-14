package com.loremind.infrastructure.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.loremind.domain.gamesystemcontext.RulesImportProgress;
import com.loremind.domain.gamesystemcontext.RulesImportResult;
import com.loremind.domain.gamesystemcontext.ports.exceptions.RulesImportException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Tests unitaires purs (JUnit 5 + Mockito, sans Spring/réseau) de
 * {@link BrainRulesImportClient} :
 *  - one-shot via RestTemplate (importRules) ;
 *  - streaming SSE via WebClient + ExchangeFunction (importRulesStreaming).
 * Couvre aussi indirectement les getters du DTO {@link BrainRulesImportResponse}.
 */
class BrainRulesImportClientTest {

    private static final String BASE_URL = "http://brain";

    private RestTemplate restTemplate;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        restTemplate = mock(RestTemplate.class);
        objectMapper = new ObjectMapper();
    }

    /** Construit le client avec un WebClient câblé sur l'ExchangeFunction fournie. */
    private BrainRulesImportClient client(ExchangeFunction ef) {
        WebClient.Builder builder = WebClient.builder().exchangeFunction(ef);
        return new BrainRulesImportClient(restTemplate, builder, objectMapper, BASE_URL, 30, "/import/rules", "/import/rules/stream");
    }

    /** Client one-shot : l'ExchangeFunction n'est jamais utilisée. */
    private BrainRulesImportClient oneShotClient() {
        return client(req -> Mono.empty());
    }

    // --- One-shot (RestTemplate) --------------------------------------------

    @Test
    void importRules_succes_retourneResultatEtCouvreGettersDuDto() {
        BrainRulesImportResponse wire = new BrainRulesImportResponse();
        wire.setSections(Map.of("Combat", "## Combat"));
        wire.setPageCount(12);
        wire.setOcrPageCount(3);
        // Couvre aussi les getters Lombok du DTO.
        assertEquals(Map.of("Combat", "## Combat"), wire.getSections());
        assertEquals(12, wire.getPageCount());
        assertEquals(3, wire.getOcrPageCount());

        when(restTemplate.postForObject(anyString(), any(), eq(BrainRulesImportResponse.class)))
                .thenReturn(wire);

        RulesImportResult result = oneShotClient().importRules(new byte[]{1, 2, 3}, "regles.pdf");

        assertEquals(Map.of("Combat", "## Combat"), result.sections());
        assertEquals(12, result.pageCount());
        assertEquals(3, result.ocrPageCount());
    }

    @Test
    void importRules_filenameNull_utiliseNomParDefaut() {
        BrainRulesImportResponse wire = new BrainRulesImportResponse();
        wire.setSections(Map.of("A", "x"));
        when(restTemplate.postForObject(anyString(), any(), eq(BrainRulesImportResponse.class)))
                .thenReturn(wire);

        // filename null -> branche du filePart anonyme (getFilename par défaut).
        RulesImportResult result = oneShotClient().importRules(new byte[]{9}, null);
        assertEquals(1, result.sections().size());
    }

    @Test
    void importRules_reponseNull_leveRulesImportException() {
        when(restTemplate.postForObject(anyString(), any(), eq(BrainRulesImportResponse.class)))
                .thenReturn(null);

        BrainRulesImportClient client = oneShotClient();
        RulesImportException ex = assertThrows(RulesImportException.class,
                () -> client.importRules(new byte[]{1}, "r.pdf"));
        assertTrue(ex.getMessage().contains("vide"));
    }

    @Test
    void importRules_sectionsNull_leveRulesImportException() {
        BrainRulesImportResponse wire = new BrainRulesImportResponse();
        wire.setSections(null);
        when(restTemplate.postForObject(anyString(), any(), eq(BrainRulesImportResponse.class)))
                .thenReturn(wire);

        BrainRulesImportClient client = oneShotClient();
        assertThrows(RulesImportException.class,
                () -> client.importRules(new byte[]{1}, "r.pdf"));
    }

    @Test
    void importRules_resourceAccess_leveRulesImportException() {
        when(restTemplate.postForObject(anyString(), any(), eq(BrainRulesImportResponse.class)))
                .thenThrow(new ResourceAccessException("timeout"));

        BrainRulesImportClient client = oneShotClient();
        RulesImportException ex = assertThrows(RulesImportException.class,
                () -> client.importRules(new byte[]{1}, "r.pdf"));
        assertTrue(ex.getMessage().contains("injoignable"));
    }

    @Test
    void importRules_httpServerError_leveRulesImportExceptionAvecStatut() {
        HttpServerErrorException http = HttpServerErrorException.create(
                HttpStatus.BAD_GATEWAY, "Bad Gateway", new HttpHeaders(), new byte[0], null);
        when(restTemplate.postForObject(anyString(), any(), eq(BrainRulesImportResponse.class)))
                .thenThrow(http);

        BrainRulesImportClient client = oneShotClient();
        RulesImportException ex = assertThrows(RulesImportException.class,
                () -> client.importRules(new byte[]{1}, "r.pdf"));
        assertTrue(ex.getMessage().contains("502"));
    }

    @Test
    void importRules_erreurInattendue_leveRulesImportException() {
        when(restTemplate.postForObject(anyString(), any(), eq(BrainRulesImportResponse.class)))
                .thenThrow(new IllegalStateException("boom"));

        BrainRulesImportClient client = oneShotClient();
        RulesImportException ex = assertThrows(RulesImportException.class,
                () -> client.importRules(new byte[]{1}, "r.pdf"));
        assertTrue(ex.getMessage().contains("inattendue"));
    }

    // --- Collecteur de callbacks pour le streaming --------------------------

    private static final class Collector {
        final List<RulesImportProgress> progress = new ArrayList<>();
        final AtomicInteger heartbeats = new AtomicInteger();
        final List<String> statuses = new ArrayList<>();
        final AtomicReference<RulesImportResult> done = new AtomicReference<>();
        final AtomicReference<Throwable> error = new AtomicReference<>();
    }

    private void runStreaming(String sse, Collector c) {
        ExchangeFunction ef = req -> Mono.just(
                ClientResponse.create(HttpStatus.OK)
                        .header(HttpHeaders.CONTENT_TYPE, MediaType.TEXT_EVENT_STREAM_VALUE)
                        .body(sse)
                        .build());
        client(ef).importRulesStreaming(
                new byte[]{1, 2}, "r.pdf",
                c.progress::add,
                c.heartbeats::incrementAndGet,
                c.statuses::add,
                c.done::set,
                c.error::set);
    }

    // --- Streaming (WebClient + SSE) ----------------------------------------

    @Test
    void streaming_tousLesEvenements_declenchentLesBonsCallbacks() {
        String sse = """
                event:extracting
                data:{}

                event:start
                data:{"total":2,"page_count":10,"ocr_page_count":1}

                event:progress
                data:{"current":1,"total":2,"new_sections":["Combat"]}

                event:heartbeat
                data:{}

                event:status
                data:{"message":"retry"}

                event:chunk_failed
                data:{"current":2,"total":2,"message":"timeout"}

                event:done
                data:{"sections":{"Combat":"## Combat"},"page_count":10,"ocr_page_count":1}

                """;

        Collector c = new Collector();
        runStreaming(sse, c);

        // extracting -> progress(0,0,0,0,[]) ; start -> progress(0,2,10,1,[]) ; progress -> progress(1,2,10,1,[Combat])
        assertEquals(3, c.progress.size());

        RulesImportProgress extracting = c.progress.get(0);
        assertEquals(0, extracting.total());
        assertTrue(extracting.newSectionTitles().isEmpty());

        RulesImportProgress start = c.progress.get(1);
        assertEquals(0, start.current());
        assertEquals(2, start.total());
        assertEquals(10, start.pageCount());
        assertEquals(1, start.ocrPageCount());

        RulesImportProgress prog = c.progress.get(2);
        assertEquals(1, prog.current());
        assertEquals(2, prog.total());
        assertEquals(10, prog.pageCount());
        assertEquals(1, prog.ocrPageCount());
        assertEquals(List.of("Combat"), prog.newSectionTitles());

        assertEquals(1, c.heartbeats.get());

        // status (readMessage -> "retry") + chunk_failed (statut formaté).
        assertEquals(2, c.statuses.size());
        assertEquals("retry", c.statuses.get(0));
        assertTrue(c.statuses.get(1).contains("Morceau 2/2"));
        assertTrue(c.statuses.get(1).contains("timeout"));

        assertNotNull(c.done.get());
        assertEquals(Map.of("Combat", "## Combat"), c.done.get().sections());
        assertEquals(10, c.done.get().pageCount());
        assertEquals(1, c.done.get().ocrPageCount());

        // done a positionné terminated -> pas d'onError.
        assertNull(c.error.get());
    }

    @Test
    void streaming_evenementError_appelleOnError() {
        String sse = "event:error\ndata:{\"message\":\"LLM saturé\"}\n\n";
        Collector c = new Collector();
        runStreaming(sse, c);

        assertNotNull(c.error.get());
        assertTrue(c.error.get() instanceof RulesImportException);
        assertTrue(c.error.get().getMessage().contains("LLM saturé"));
        assertNull(c.done.get());
    }

    @Test
    void streaming_chunkFailedSansMessage_statutAvecPoint() {
        // node sans champ "message" -> branche "." finale.
        String sse = "event:chunk_failed\ndata:{\"current\":1,\"total\":3}\n\n";
        Collector c = new Collector();
        runStreaming(sse, c);

        assertEquals(1, c.statuses.size());
        assertTrue(c.statuses.get(0).contains("Morceau 1/3 ignoré."));
    }

    @Test
    void streaming_statusDataNonJson_readMessageRenvoieDataBrut() {
        // data non-JSON -> readJson renvoie null -> readMessage retourne le data brut.
        String sse = "event:status\ndata:texte brut\n\n";
        Collector c = new Collector();
        runStreaming(sse, c);

        assertEquals(1, c.statuses.size());
        assertEquals("texte brut", c.statuses.get(0));
    }

    @Test
    void streaming_evenementInconnuAvecDataNonJson_estIgnore() {
        // Pas heartbeat/status/chunk_failed/error/extracting, et readJson==null -> return.
        String sse = "event:mystere\ndata:pas du json\n\n";
        Collector c = new Collector();
        runStreaming(sse, c);

        assertTrue(c.progress.isEmpty());
        assertTrue(c.statuses.isEmpty());
        // Aucun done/error -> flux interrompu -> onError.
        assertNotNull(c.error.get());
        assertTrue(c.error.get().getMessage().contains("interrompu"));
    }

    @Test
    void streaming_finSansDoneNiError_signaleFluxInterrompu() {
        // Que des heartbeats : pas de done/error -> branche "flux interrompu".
        String sse = "event:heartbeat\ndata:{}\n\n";
        Collector c = new Collector();
        runStreaming(sse, c);

        assertEquals(1, c.heartbeats.get());
        assertNotNull(c.error.get());
        assertTrue(c.error.get() instanceof RulesImportException);
        assertTrue(c.error.get().getMessage().contains("interrompu"));
    }

    @Test
    void streaming_erreurTransport_appelleOnErrorAvecCauseExposee() {
        ExchangeFunction ef = req -> Mono.error(new RuntimeException("boom"));
        Collector c = new Collector();
        client(ef).importRulesStreaming(
                new byte[]{1}, "r.pdf",
                c.progress::add, c.heartbeats::incrementAndGet, c.statuses::add,
                c.done::set, c.error::set);

        assertNotNull(c.error.get());
        assertTrue(c.error.get() instanceof RulesImportException);
        // La cause réelle (type + message) est exposée dans le message.
        assertTrue(c.error.get().getMessage().contains("boom"));
        assertNotNull(c.error.get().getCause());
    }

    @Test
    void streaming_filenameVide_utiliseNomParDefautSansErreur() {
        // filename vide -> branches "rules.pdf" du filePart et du part().filename().
        String sse = "event:done\ndata:{\"sections\":{},\"page_count\":0,\"ocr_page_count\":0}\n\n";
        Collector c = new Collector();
        ExchangeFunction ef = req -> Mono.just(
                ClientResponse.create(HttpStatus.OK)
                        .header(HttpHeaders.CONTENT_TYPE, MediaType.TEXT_EVENT_STREAM_VALUE)
                        .body(sse)
                        .build());
        client(ef).importRulesStreaming(
                new byte[]{1}, "  ",
                c.progress::add, c.heartbeats::incrementAndGet, c.statuses::add,
                c.done::set, c.error::set);

        assertNotNull(c.done.get());
        assertTrue(c.done.get().sections().isEmpty());
        assertNull(c.error.get());
    }

    @Test
    void streaming_done_carriesBothLanguages() {
        String sse = "event:done\ndata:{\"sections\":{\"Combat\":\"d20\"},\"page_count\":2,\"ocr_page_count\":0,"
                + "\"source_language\":\"fr\",\"sections_by_language\":{\"fr\":{\"Combat\":\"d20\"},"
                + "\"en\":{\"Fighting\":\"d20 roll\"}}}\n\n";
        Collector c = new Collector();
        ExchangeFunction ef = req -> Mono.just(
                ClientResponse.create(HttpStatus.OK)
                        .header(HttpHeaders.CONTENT_TYPE, MediaType.TEXT_EVENT_STREAM_VALUE)
                        .body(sse)
                        .build());
        client(ef).importRulesStreaming(
                new byte[]{1}, "r.pdf",
                c.progress::add, c.heartbeats::incrementAndGet, c.statuses::add,
                c.done::set, c.error::set);

        assertNotNull(c.done.get());
        assertEquals("fr", c.done.get().sourceLanguage());
        assertEquals(java.util.Map.of("Fighting", "d20 roll"), c.done.get().sectionsByLanguage().get("en"));
        assertEquals(java.util.Map.of("Combat", "d20"), c.done.get().sectionsByLanguage().get("fr"));
    }

    // --- Règles extraites conservées si la traduction échoue ------------------

    @Test
    void streaming_carriesHowTheBookWasSplit() {
        String sse = "event:extracted" + NL + "data:{" + Q + "sections" + Q + ":{" + Q + "Combat" + Q + ":" + Q + "d20" + Q + "},"
                + Q + "source_language" + Q + ":" + Q + "en" + Q + "," + Q + "split_method" + Q + ":" + Q + "bookmarks" + Q + "}" + NL + NL
                + "event:error" + NL + "data:{" + Q + "message" + Q + ":" + Q + "traduction KO" + Q + "}" + NL + NL;
        Collector rescued = new Collector();
        runStreaming(sse, rescued);
        // Règles livrées sans traduction : la méthode de découpage est celle de l'extraction.
        assertEquals("bookmarks", rescued.done.get().splitMethod());

        String done = "event:done" + NL + "data:{" + Q + "sections" + Q + ":{" + Q + "Combat" + Q + ":" + Q + "d20" + Q + "},"
                + Q + "page_count" + Q + ":2," + Q + "ocr_page_count" + Q + ":0," + Q + "split_method" + Q + ":" + Q + "headings" + Q + "}" + NL + NL;
        Collector finished = new Collector();
        runStreaming(done, finished);
        assertEquals("headings", finished.done.get().splitMethod());

        // Brain antérieur : le champ est absent.
        Collector old = new Collector();
        runStreaming("event:done" + NL + "data:{" + Q + "sections" + Q + ":{}," + Q + "page_count" + Q + ":0," + Q + "ocr_page_count" + Q + ":0}" + NL + NL, old);
        assertNull(old.done.get().splitMethod());
    }

    private static final String NL = String.valueOf((char) 10);
    private static final String Q = String.valueOf((char) 34);

    private static final String EXTRACTED = "event:extracted\ndata:{\"sections\":{\"Combat\":\"d20 roll\"},"
            + "\"source_language\":\"en\",\"page_count\":29,\"ocr_page_count\":2}\n\n";

    @Test
    void streaming_brainErrorAfterExtraction_deliversTheRulesInTheirOwnLanguage() {
        Collector c = new Collector();
        runStreaming(EXTRACTED + "event:error\ndata:{\"message\":\"traduction KO\"}\n\n", c);

        assertNull(c.error.get());
        assertNotNull(c.done.get());
        assertEquals(Map.of("Combat", "d20 roll"), c.done.get().sections());
        assertEquals(29, c.done.get().pageCount());
        assertEquals(2, c.done.get().ocrPageCount());
        assertEquals("en", c.done.get().sourceLanguage());
        // Seule la langue du livre est fournie : l'autre onglet reste vide.
        assertEquals(Map.of("en", Map.of("Combat", "d20 roll")), c.done.get().sectionsByLanguage());
        assertTrue(c.done.get().untranslatedTitles().isEmpty());
    }

    @Test
    void streaming_streamCutAfterExtraction_deliversTheRulesInTheirOwnLanguage() {
        // Flux coupé pendant la traduction (ni done ni error) : les règles ne sont pas perdues.
        Collector c = new Collector();
        runStreaming(EXTRACTED + "event:heartbeat\ndata:{}\n\n", c);

        assertNull(c.error.get());
        assertNotNull(c.done.get());
        assertEquals(Map.of("Combat", "d20 roll"), c.done.get().sections());
    }

    @Test
    void streaming_emptyExtraction_isNotARescue() {
        String sse = "event:extracted\ndata:{\"sections\":{},\"source_language\":\"en\"}\n\n"
                + "event:error\ndata:{\"message\":\"rien d'exploitable\"}\n\n";
        Collector c = new Collector();
        runStreaming(sse, c);

        assertNull(c.done.get());
        assertNotNull(c.error.get());
        assertTrue(c.error.get().getMessage().contains("rien d'exploitable"));
    }

    @Test
    void streaming_done_replacesTheExtractionAndListsTheUntranslatedSections() {
        String sse = EXTRACTED + "event:done\ndata:{\"sections\":{\"Combat\":\"d20 roll\",\"Magic\":\"spells\"},"
                + "\"page_count\":29,\"ocr_page_count\":2,\"source_language\":\"en\","
                + "\"sections_by_language\":{\"en\":{\"Combat\":\"d20 roll\",\"Magic\":\"spells\"},"
                + "\"fr\":{\"Combat\":\"jet de d20\",\"Magic\":\"spells\"}},\"untranslated\":[\"Magic\"]}\n\n";
        Collector c = new Collector();
        runStreaming(sse, c);

        assertNull(c.error.get());
        assertEquals(2, c.done.get().sections().size());
        assertEquals(List.of("Magic"), c.done.get().untranslatedTitles());
        assertEquals("spells", c.done.get().sectionsByLanguage().get("fr").get("Magic"));
    }

    /**
     * Livre entier en deux langues : l'évènement {@code done} dépasse largement les 256 Ko
     * par défaut de WebClient. Vrai serveur HTTP local (une ExchangeFunction simulée ne
     * passe pas par les codecs du client, donc ne verrait pas la limite).
     */
    @Test
    void streaming_acceptsAVeryLargeDoneEvent() throws Exception {
        String big = "x".repeat(600_000);
        String sse = "event:done\ndata:{\"sections\":{\"Combat\":\"" + big + "\"},\"page_count\":300,"
                + "\"ocr_page_count\":0,\"source_language\":\"fr\",\"sections_by_language\":{\"fr\":{\"Combat\":\""
                + big + "\"},\"en\":{\"Fighting\":\"" + big + "\"}}}\n\n";
        byte[] payload = sse.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        com.sun.net.httpserver.HttpServer server =
                com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/import/rules/stream", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().add(HttpHeaders.CONTENT_TYPE, MediaType.TEXT_EVENT_STREAM_VALUE);
            exchange.sendResponseHeaders(200, payload.length);
            try (var out = exchange.getResponseBody()) {
                out.write(payload);
            }
        });
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort();
            BrainRulesImportClient real = new BrainRulesImportClient(restTemplate, WebClient.builder(), objectMapper,
                    url, 30, "/import/rules", "/import/rules/stream");
            Collector c = new Collector();
            real.importRulesStreaming(new byte[]{1}, "r.pdf",
                    c.progress::add, c.heartbeats::incrementAndGet, c.statuses::add, c.done::set, c.error::set);

            assertNull(c.error.get());
            assertNotNull(c.done.get());
            assertEquals(600_000, c.done.get().sectionsByLanguage().get("en").get("Fighting").length());
        } finally {
            server.stop(0);
        }
    }
}
