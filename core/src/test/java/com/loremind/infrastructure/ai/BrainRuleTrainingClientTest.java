package com.loremind.infrastructure.ai;

import com.loremind.domain.gamesystemcontext.RuleDrillReview;
import com.loremind.domain.gamesystemcontext.RuleDrillReview.Verdict;
import com.loremind.domain.gamesystemcontext.ports.RuleTrainingCoach.DrillCandidate;
import com.loremind.domain.gamesystemcontext.ports.RuleTrainingCoach.SceneBrief;
import com.loremind.domain.gamesystemcontext.ports.exceptions.RuleTrainingException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Client du Brain pour l'entraînement aux règles : requêtes envoyées, réponses lues, pannes traduites. */
class BrainRuleTrainingClientTest {

    private static final String DRILLS_URL = "http://brain:8000/generate/rule-drills";
    private static final String REVIEW_URL = "http://brain:8000/generate/rule-drill-review";

    private final RestTemplate restTemplate = mock(RestTemplate.class);
    private final BrainRuleTrainingClient client = new BrainRuleTrainingClient(restTemplate, "http://brain:8000");

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void prepare_envoieLesReglesEtLesScenes_etLitLesSituations() {
        Map<String, Object> full = new LinkedHashMap<>();
        full.put("scene", 2);
        full.put("situation", "Un joueur frappe.");
        full.put("section", "Combat");
        full.put("excerpt", "Une attaque réussit si…");
        full.put("ruling", "Jet contre la Garde.");
        Map<String, Object> bare = new LinkedHashMap<>();
        bare.put("scene", "deux");
        bare.put("situation", "Le groupe dort.");
        when(restTemplate.postForObject(eq(DRILLS_URL), any(), eq(Map.class))).thenReturn(Map.of(
                "drills", Arrays.asList(full, bare, "pas un objet")));

        List<DrillCandidate> candidates = client.prepare("Brumes", Map.of("Combat", "Une attaque…"),
                List.of(new SceneBrief("La crypte", "rencontre ou combat", "Lieu : sous la chapelle")), 5, List.of("Déjà posée"));

        ArgumentCaptor<HttpEntity> sent = ArgumentCaptor.forClass(HttpEntity.class);
        verify(restTemplate).postForObject(eq(DRILLS_URL), sent.capture(), eq(Map.class));
        assertThat((Map<String, Object>) sent.getValue().getBody())
                .containsEntry("system_name", "Brumes")
                .containsEntry("sections", Map.of("Combat", "Une attaque…"))
                .containsEntry("scenes", List.of(Map.of(
                        "name", "La crypte", "kind", "rencontre ou combat", "text", "Lieu : sous la chapelle")))
                .containsEntry("count", 5)
                .containsEntry("avoid", List.of("Déjà posée"));
        assertThat(candidates).containsExactly(
                new DrillCandidate(2, "Un joueur frappe.", "Combat", "Une attaque réussit si…", "Jet contre la Garde."),
                new DrillCandidate(0, "Le groupe dort.", "", "", ""));
    }

    @Test
    void prepare_tolereLesValeursAbsentes() {
        when(restTemplate.postForObject(eq(DRILLS_URL), any(), eq(Map.class))).thenReturn(Map.of("autre", "chose"));

        assertThat(client.prepare(null, null, null, 5, null)).isEmpty();
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void review_envoieLaDecisionEtLitLeVerdict() {
        when(restTemplate.postForObject(eq(REVIEW_URL), any(), eq(Map.class)))
                .thenReturn(Map.of("verdict", " Partial ", "feedback", " Il manque la Garde. "));

        RuleDrillReview review = client.review("Brumes", "Combat", "Une attaque…", "Un joueur frappe.",
                "Une attaque réussit si…", null, "Je demande un jet.");

        ArgumentCaptor<HttpEntity> sent = ArgumentCaptor.forClass(HttpEntity.class);
        verify(restTemplate).postForObject(eq(REVIEW_URL), sent.capture(), eq(Map.class));
        assertThat((Map<String, Object>) sent.getValue().getBody())
                .containsEntry("section_title", "Combat")
                .containsEntry("section_text", "Une attaque…")
                .containsEntry("situation", "Un joueur frappe.")
                .containsEntry("ruling", "")
                .containsEntry("answer", "Je demande un jet.");
        assertThat(review).isEqualTo(new RuleDrillReview(Verdict.PARTIAL, "Il manque la Garde."));
    }

    @Test
    void review_refuseUnVerdictInconnuOuUnRetourVide() {
        when(restTemplate.postForObject(eq(REVIEW_URL), any(), eq(Map.class)))
                .thenReturn(Map.of("verdict", "bravo", "feedback", "ok"));
        assertThatThrownBy(() -> client.review("X", "S", "T", "Sit", "E", "R", "A"))
                .isInstanceOf(RuleTrainingException.class).hasMessageContaining("inexploitable");

        when(restTemplate.postForObject(eq(REVIEW_URL), any(), eq(Map.class)))
                .thenReturn(Map.of("verdict", "right", "feedback", "  "));
        assertThatThrownBy(() -> client.review("X", "S", "T", "Sit", "E", "R", "A"))
                .isInstanceOf(RuleTrainingException.class).hasMessageContaining("inexploitable");
    }

    @Test
    void prepare_traduitLesPannesDuBrain() {
        when(restTemplate.postForObject(eq(DRILLS_URL), any(), eq(Map.class)))
                .thenThrow(new ResourceAccessException("timeout"));
        assertThatThrownBy(() -> client.prepare("X", Map.of(), List.of(), 5, List.of()))
                .isInstanceOf(RuleTrainingException.class).hasMessageContaining("injoignable");

        when(restTemplate.postForObject(eq(DRILLS_URL), any(), eq(Map.class)))
                .thenThrow(HttpServerErrorException.create(HttpStatus.BAD_GATEWAY, "Bad Gateway", null,
                        "{\"detail\":\"clé refusée\"}".getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8));
        assertThatThrownBy(() -> client.prepare("X", Map.of(), List.of(), 5, List.of()))
                .isInstanceOf(RuleTrainingException.class).hasMessageContaining("HTTP 502").hasMessageContaining("clé refusée");

        when(restTemplate.postForObject(eq(DRILLS_URL), any(), eq(Map.class))).thenThrow(new IllegalStateException("boum"));
        assertThatThrownBy(() -> client.prepare("X", Map.of(), List.of(), 5, List.of()))
                .isInstanceOf(RuleTrainingException.class).hasMessageContaining("inattendue");

        when(restTemplate.postForObject(eq(DRILLS_URL), any(), eq(Map.class))).thenReturn(null);
        assertThatThrownBy(() -> client.prepare("X", Map.of(), List.of(), 5, List.of()))
                .isInstanceOf(RuleTrainingException.class).hasMessageContaining("vide");
    }
}
