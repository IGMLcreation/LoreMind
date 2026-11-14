package com.loremind.infrastructure.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loremind.domain.campaigncontext.generation.CampaignImportProgress;
import com.loremind.domain.campaigncontext.generation.CampaignImportProposal;
import com.loremind.domain.campaigncontext.generation.CampaignImportProposal.ArcProposal;
import com.loremind.domain.campaigncontext.generation.CampaignImportProposal.ChapterProposal;
import com.loremind.domain.campaigncontext.generation.CampaignImportProposal.NpcProposal;
import com.loremind.domain.campaigncontext.generation.CampaignImportProposal.Outcome;
import com.loremind.domain.campaigncontext.generation.CampaignImportProposal.RoomProposal;
import com.loremind.domain.campaigncontext.generation.CampaignImportProposal.SceneProposal;
import com.loremind.domain.campaigncontext.ports.exceptions.CampaignImportException;
import com.loremind.domain.campaigncontext.ports.CampaignPdfImporter;
import com.loremind.infrastructure.web.config.UserLanguageHolder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Adapter de sortie : implémente {@link CampaignPdfImporter} en appelant le
 * Brain Python via WebClient + SSE (POST /import/campaign/stream).
 * <p>
 * Le secret inter-service est ajouté par le WebClientCustomizer. Le timeout est
 * long (import d'un livre entier = nombreux appels LLM en série).
 */
@Component
public class BrainCampaignImportClient implements CampaignPdfImporter {

    private static final Logger log = LoggerFactory.getLogger(BrainCampaignImportClient.class);

    private static final ParameterizedTypeReference<ServerSentEvent<String>> SSE_STRING_TYPE =
            new ParameterizedTypeReference<>() {};
    /** Champ JSON répété du proposal d'arbre (arc/chapitre/scène/salle/PNJ). */
    private static final String FIELD_DESCRIPTION = "description";
    /** Champ JSON : façon dont le livre a été découpé (table des matières, titres). */
    private static final String FIELD_SPLIT_METHOD = "split_method";

    private final WebClient webClient;
    private final BrainSseImportSupport sse;
    private final long importTimeoutSeconds;
    // Route du Brain surchargeable par config (défaut = contrat d'API actuel).
    private final String importCampaignStreamPath;

    public BrainCampaignImportClient(
            WebClient.Builder webClientBuilder,
            ObjectMapper objectMapper,
            @Value("${brain.base-url}") String baseUrl,
            @Value("${brain.import-timeout-seconds:600}") long importTimeoutSeconds,
            @Value("${brain.paths.import-campaign:/import/campaign/stream}") String importCampaignStreamPath) {
        this.webClient = BrainSseImportSupport.importWebClient(webClientBuilder, baseUrl);
        this.sse = new BrainSseImportSupport(objectMapper);
        this.importTimeoutSeconds = importTimeoutSeconds;
        this.importCampaignStreamPath = importCampaignStreamPath;
    }

    /** Callbacks de streaming groupés (réduit le nombre de paramètres de handleEvent). */
    private record ImportCallbacks(
            Consumer<CampaignImportProgress> onProgress,
            Runnable onHeartbeat,
            Consumer<String> onStatus,
            Consumer<CampaignImportProposal> onDone,
            Consumer<Throwable> onError) {}

    @Override
    public void importCampaignStreaming(
            byte[] pdfBytes,
            String filename,
            Consumer<CampaignImportProgress> onProgress,
            Runnable onHeartbeat,
            Consumer<String> onStatus,
            Consumer<CampaignImportProposal> onDone,
            Consumer<Throwable> onError) {

        MultipartBodyBuilder parts = new MultipartBodyBuilder();
        parts.part("file", sse.filePart(pdfBytes, filename, "campaign.pdf"))
                .filename(filename == null || filename.isBlank() ? "campaign.pdf" : filename);

        Flux<ServerSentEvent<String>> flux = webClient.post()
                .uri(importCampaignStreamPath)
                .header(UserLanguageHolder.HEADER, UserLanguageHolder.get())
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .accept(MediaType.TEXT_EVENT_STREAM)
                .body(BodyInserters.fromMultipartData(parts.build()))
                .retrieve()
                .bodyToFlux(SSE_STRING_TYPE);

        int[] pageCount = {0};
        int[] ocrPageCount = {0};
        boolean[] terminated = {false};
        // Campagne découpée d'après la structure du livre, reçue AVANT les passes de l'IA
        // (évènement `extracted`) : elle porte déjà le texte du livre. Si la suite échoue
        // (aides ou traduction en panne, flux coupé), on la livre telle quelle plutôt que de
        // perdre tout l'import : synopsis, fiches de PNJ et traduction sont un plus.
        CampaignImportProposal[] extracted = {null};
        Consumer<Throwable> onFailure = error -> {
            CampaignImportProposal kept = extracted[0];
            if (kept == null) {
                onError.accept(error);
                return;
            }
            extracted[0] = null;
            log.warn("Import de campagne : passes de l'IA interrompues ({}) — campagne livrée avec "
                    + "le texte du livre.", error.getMessage());
            onDone.accept(kept);
        };
        ImportCallbacks callbacks = new ImportCallbacks(onProgress, onHeartbeat, onStatus, onDone, onFailure);

        sse.runStream(
                flux, importTimeoutSeconds, terminated,
                event -> handleEvent(event, pageCount, ocrPageCount, terminated, extracted, callbacks),
                onFailure, CampaignImportException::new);
    }

    private void handleEvent(
            ServerSentEvent<String> ssEvent,
            int[] pageCount,
            int[] ocrPageCount,
            boolean[] terminated,
            CampaignImportProposal[] extracted,
            ImportCallbacks callbacks) {

        String event = ssEvent.event();
        String data = ssEvent.data() == null ? "" : ssEvent.data();

        if ("heartbeat".equals(event)) {
            // Keep-alive du Brain pendant un appel LLM long : à PROPAGER jusqu'au
            // navigateur, sinon nginx (proxy_read_timeout) coupe le SSE Core→front.
            callbacks.onHeartbeat().run();
            return;
        }
        if ("status".equals(event)) {
            // Message d'attente lisible (retry sur fournisseur saturé, morceau
            // re-découpé…) : affiché par l'UI au lieu de n'exister qu'en logs.
            callbacks.onStatus().accept(sse.readMessage(data));
            return;
        }
        if ("chunk_failed".equals(event)) {
            callbacks.onStatus().accept(sse.chunkFailedStatus(data));
            return;
        }
        if ("error".equals(event)) {
            terminated[0] = true;
            callbacks.onError().accept(new CampaignImportException(
                    "Le Brain a signalé une erreur : " + sse.readMessage(data)));
            return;
        }
        if ("extracting".equals(event)) {
            callbacks.onProgress().accept(new CampaignImportProgress(0, 0, 0, 0, 0, 0, 0, 0));
            return;
        }

        JsonNode node = sse.readJson(data);
        if (node == null) return;

        if ("start".equals(event)) {
            pageCount[0] = node.path("page_count").asInt();
            ocrPageCount[0] = node.path("ocr_page_count").asInt();
            callbacks.onProgress().accept(new CampaignImportProgress(
                    0, node.path("total").asInt(), pageCount[0], ocrPageCount[0], 0, 0, 0, 0));
        } else if ("progress".equals(event)) {
            callbacks.onProgress().accept(new CampaignImportProgress(
                    node.path("current").asInt(),
                    node.path("total").asInt(),
                    pageCount[0],
                    ocrPageCount[0],
                    node.path("arc_count").asInt(),
                    node.path("chapter_count").asInt(),
                    node.path("scene_count").asInt(),
                    node.path("npc_count").asInt()));
        } else if ("extracted".equals(event)) {
            List<ArcProposal> arcs = toArcs(node.path("arcs"));
            if (!arcs.isEmpty()) {
                // Livrée seulement si la suite échoue : les passes de l'IA n'auront pas abouti.
                extracted[0] = new CampaignImportProposal(arcs, toNpcs(node.path("npcs")),
                        new Outcome(node.path(FIELD_SPLIT_METHOD).asText(null), null, 0, 0, true));
            }
        } else if ("done".equals(event)) {
            terminated[0] = true;
            extracted[0] = null;
            callbacks.onDone().accept(new CampaignImportProposal(
                    toArcs(node.path("arcs")), toNpcs(node.path("npcs")), toOutcome(node)));
        }
    }

    /** Compte rendu de l'import par la structure du livre ; null si l'IA a fait le découpage. */
    private static Outcome toOutcome(JsonNode done) {
        String method = done.path(FIELD_SPLIT_METHOD).asText(null);
        if (method == null || method.isBlank()) {
            return null;
        }
        return new Outcome(
                method,
                done.path("source_language").asText(null),
                done.path("untranslated").asInt(),
                done.path("skipped").asInt(),
                false);
    }

    // --- Parsing de l'arbre --------------------------------------------------

    private List<ArcProposal> toArcs(JsonNode arcsNode) {
        List<ArcProposal> arcs = new ArrayList<>();
        if (arcsNode != null && arcsNode.isArray()) {
            for (JsonNode arc : arcsNode) {
                arcs.add(new ArcProposal(
                        text(arc, "name"),
                        text(arc, FIELD_DESCRIPTION),
                        text(arc, "type"),
                        toChapters(arc.path("chapters")),
                        null));
            }
        }
        return arcs;
    }

    private List<ChapterProposal> toChapters(JsonNode chaptersNode) {
        List<ChapterProposal> chapters = new ArrayList<>();
        if (chaptersNode != null && chaptersNode.isArray()) {
            for (JsonNode ch : chaptersNode) {
                chapters.add(new ChapterProposal(
                        text(ch, "name"),
                        text(ch, FIELD_DESCRIPTION),
                        toScenes(ch.path("scenes")),
                        null));
            }
        }
        return chapters;
    }

    private List<SceneProposal> toScenes(JsonNode scenesNode) {
        List<SceneProposal> scenes = new ArrayList<>();
        if (scenesNode != null && scenesNode.isArray()) {
            for (JsonNode sc : scenesNode) {
                scenes.add(new SceneProposal(
                        text(sc, "name"), text(sc, FIELD_DESCRIPTION),
                        text(sc, "player_narration"), text(sc, "gm_notes"),
                        toRooms(sc.path("rooms")), null));
            }
        }
        return scenes;
    }

    private List<RoomProposal> toRooms(JsonNode roomsNode) {
        List<RoomProposal> rooms = new ArrayList<>();
        if (roomsNode != null && roomsNode.isArray()) {
            for (JsonNode rm : roomsNode) {
                rooms.add(new RoomProposal(
                        text(rm, "name"), text(rm, FIELD_DESCRIPTION),
                        text(rm, "enemies"), text(rm, "loot")));
            }
        }
        return rooms;
    }

    private List<NpcProposal> toNpcs(JsonNode npcsNode) {
        List<NpcProposal> npcs = new ArrayList<>();
        if (npcsNode != null && npcsNode.isArray()) {
            for (JsonNode n : npcsNode) {
                npcs.add(new NpcProposal(text(n, "name"), text(n, FIELD_DESCRIPTION)));
            }
        }
        return npcs;
    }

    // --- Helpers -------------------------------------------------------------

    private static String text(JsonNode node, String field) {
        JsonNode v = node.path(field);
        return v.isMissingNode() || v.isNull() ? "" : v.asText();
    }
}
