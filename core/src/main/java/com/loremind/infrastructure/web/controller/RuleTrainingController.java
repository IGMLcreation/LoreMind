package com.loremind.infrastructure.web.controller;

import com.loremind.application.gamesystemcontext.RuleTrainingService;
import com.loremind.application.gamesystemcontext.RuleTrainingService.Options;
import com.loremind.application.gamesystemcontext.RuleTrainingService.Series;
import com.loremind.domain.gamesystemcontext.RuleDrillReview;
import com.loremind.domain.gamesystemcontext.ports.exceptions.RuleTrainingException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/**
 * Entraînement aux règles d'une campagne : le MJ tranche des situations tirées de ses scènes
 * et lit un corrigé qui cite les règles de son système. Rien n'est enregistré.
 *
 * <ul>
 *   <li>{@code GET  .../options} — sections de règles et scènes proposées au choix ;</li>
 *   <li>{@code POST .../series}  — une série de situations, corrigé compris (un appel à l'IA) ;</li>
 *   <li>{@code POST .../review}  — comparaison de la décision écrite par le MJ (un appel à l'IA).</li>
 * </ul>
 * 400 si la campagne est inconnue, sans système ou sans règles ; 502 si l'IA est indisponible.
 */
@RestController
@RequestMapping("/api/campaigns/{campaignId}/rule-training")
public class RuleTrainingController {

    private static final Logger log = LoggerFactory.getLogger(RuleTrainingController.class);

    public record SectionDto(String title, int chars, List<String> suggestedFor, boolean otherLanguage) {}

    public record SceneDto(String id, String name, String type) {}

    public record AdventureDto(String id, String arcId, String name, boolean sideQuest, List<SceneDto> scenes) {}

    /** {@code status} : {@code READY}, {@code NO_SYSTEM} ou {@code NO_RULES}. */
    public record OptionsResponse(String status, String gameSystemId, String gameSystemName,
                                  List<SectionDto> sections, List<AdventureDto> adventures) {}

    public record SeriesRequest(List<String> sceneIds, List<String> sectionTitles, List<String> avoid) {}

    public record DrillDto(String sceneId, String sceneName, String situation,
                           String section, String excerpt, String ruling) {}

    public record SeriesResponse(String gameSystemName, List<DrillDto> drills, List<String> sections, int dropped) {}

    public record ReviewRequest(String section, String situation, String excerpt, String ruling, String answer) {}

    /** {@code verdict} : {@code right}, {@code partial} ou {@code off}. */
    public record ReviewResponse(String verdict, String feedback) {}

    private final RuleTrainingService service;

    public RuleTrainingController(RuleTrainingService service) {
        this.service = service;
    }

    @GetMapping("/options")
    public ResponseEntity<OptionsResponse> options(@PathVariable String campaignId) {
        Options o = service.options(campaignId);
        return ResponseEntity.ok(new OptionsResponse(
                o.status().name(), o.gameSystemId(), o.gameSystemName(),
                o.sections().stream()
                        .map(s -> new SectionDto(s.title(), s.chars(), s.suggestedFor().stream().map(Enum::name).toList(),
                                s.otherLanguage()))
                        .toList(),
                o.adventures().stream()
                        .map(a -> new AdventureDto(a.id(), a.arcId(), a.name(), a.sideQuest(),
                                a.scenes().stream().map(s -> new SceneDto(s.id(), s.name(), s.type().name())).toList()))
                        .toList()));
    }

    @PostMapping("/series")
    public ResponseEntity<SeriesResponse> series(@PathVariable String campaignId, @RequestBody SeriesRequest body) {
        try {
            Series series = service.prepare(campaignId, body.sceneIds(), body.sectionTitles(), body.avoid());
            return ResponseEntity.ok(new SeriesResponse(
                    series.gameSystemName(),
                    series.drills().stream()
                            .map(d -> new DrillDto(d.sceneId(), d.sceneName(), d.situation(),
                                    d.section(), d.excerpt(), d.ruling()))
                            .toList(),
                    series.sections(), series.dropped()));
        } catch (RuleTrainingException e) {
            log.warn("Série d'entraînement aux règles échouée : {}", e.getMessage());
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, e.getMessage(), e);
        }
    }

    @PostMapping("/review")
    public ResponseEntity<ReviewResponse> review(@PathVariable String campaignId, @RequestBody ReviewRequest body) {
        try {
            RuleDrillReview review = service.review(campaignId, body.section(), body.situation(),
                    body.excerpt(), body.ruling(), body.answer());
            return ResponseEntity.ok(new ReviewResponse(review.verdict().wireName(), review.feedback()));
        } catch (RuleTrainingException e) {
            log.warn("Comparaison d'une réponse d'entraînement échouée : {}", e.getMessage());
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, e.getMessage(), e);
        }
    }
}
