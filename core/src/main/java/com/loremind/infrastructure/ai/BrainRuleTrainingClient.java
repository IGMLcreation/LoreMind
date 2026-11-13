package com.loremind.infrastructure.ai;

import com.loremind.domain.gamesystemcontext.RuleDrillReview;
import com.loremind.domain.gamesystemcontext.RuleDrillReview.Verdict;
import com.loremind.domain.gamesystemcontext.ports.RuleTrainingCoach;
import com.loremind.domain.gamesystemcontext.ports.exceptions.RuleTrainingException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.client.RestTemplate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Adapter de sortie : entraînement aux règles via le Brain ({@code POST /generate/rule-drills}
 * et {@code POST /generate/rule-drill-review}, one-shot). La langue de l'interface est relayée
 * par l'intercepteur du RestTemplate (en-tête {@code X-User-Language}).
 */
@Component
public class BrainRuleTrainingClient implements RuleTrainingCoach {

    private static final String DRILLS_PATH = "/generate/rule-drills";
    private static final String REVIEW_PATH = "/generate/rule-drill-review";

    private final RestTemplate restTemplate;
    private final String baseUrl;

    public BrainRuleTrainingClient(RestTemplate restTemplate, @Value("${brain.base-url}") String baseUrl) {
        this.restTemplate = restTemplate;
        this.baseUrl = baseUrl;
    }

    @Override
    public List<DrillCandidate> prepare(String systemName, Map<String, String> sections,
                                        List<SceneBrief> scenes, int count, List<String> avoid) {
        List<Map<String, String>> sceneDtos = new ArrayList<>();
        for (SceneBrief scene : scenes == null ? List.<SceneBrief>of() : scenes) {
            Map<String, String> dto = new LinkedHashMap<>();
            dto.put("name", nz(scene.name()));
            dto.put("kind", nz(scene.kind()));
            dto.put("text", nz(scene.text()));
            sceneDtos.add(dto);
        }
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("system_name", nz(systemName));
        req.put("sections", sections == null ? Map.of() : sections);
        req.put("scenes", sceneDtos);
        req.put("count", count);
        req.put("avoid", avoid == null ? List.of() : avoid);
        return parseDrills(call(DRILLS_PATH, req));
    }

    @Override
    public RuleDrillReview review(String systemName, String sectionTitle, String sectionText,
                                  String situation, String excerpt, String ruling, String answer) {
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("system_name", nz(systemName));
        req.put("section_title", nz(sectionTitle));
        req.put("section_text", nz(sectionText));
        req.put("situation", nz(situation));
        req.put("excerpt", nz(excerpt));
        req.put("ruling", nz(ruling));
        req.put("answer", nz(answer));
        return parseReview(call(REVIEW_PATH, req));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> call(String path, Map<String, Object> req) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        Map<String, Object> resp;
        try {
            resp = restTemplate.postForObject(baseUrl + path, new HttpEntity<>(req, headers), Map.class);
        } catch (ResourceAccessException e) {
            throw new RuleTrainingException("Le Brain est injoignable (timeout ou arrêté).", e);
        } catch (RestClientResponseException e) {
            throw new RuleTrainingException(
                    "Le Brain a répondu HTTP " + e.getStatusCode().value() + " : " + e.getResponseBodyAsString(), e);
        } catch (Exception e) {
            throw new RuleTrainingException("Erreur inattendue lors de l'appel au Brain.", e);
        }
        if (resp == null) throw new RuleTrainingException("Le Brain a renvoyé une réponse vide.");
        return resp;
    }

    /** Lecture tolérante : une entrée mal formée est ignorée, la vérification est faite en amont. */
    static List<DrillCandidate> parseDrills(Map<String, Object> resp) {
        List<DrillCandidate> out = new ArrayList<>();
        if (!(resp.get("drills") instanceof List<?> drills)) return out;
        for (Object entry : drills) {
            if (!(entry instanceof Map<?, ?> drill)) continue;
            out.add(new DrillCandidate(
                    drill.get("scene") instanceof Number n ? n.intValue() : 0,
                    text(drill.get("situation")),
                    text(drill.get("section")),
                    text(drill.get("excerpt")),
                    text(drill.get("ruling"))));
        }
        return out;
    }

    static RuleDrillReview parseReview(Map<String, Object> resp) {
        Verdict verdict = Verdict.fromWireName(text(resp.get("verdict")))
                .orElseThrow(() -> new RuleTrainingException("Le Brain a renvoyé une comparaison inexploitable."));
        String feedback = text(resp.get("feedback")).strip();
        if (feedback.isEmpty()) {
            throw new RuleTrainingException("Le Brain a renvoyé une comparaison inexploitable.");
        }
        return new RuleDrillReview(verdict, feedback);
    }

    private static String text(Object value) {
        return value == null ? "" : value.toString();
    }

    private static String nz(String value) {
        return value == null ? "" : value;
    }
}
