package com.loremind.infrastructure.ai;

import com.loremind.domain.gamesystemcontext.SheetKind;
import com.loremind.domain.gamesystemcontext.ports.SheetTemplateAdvisor.Candidate;
import com.loremind.domain.gamesystemcontext.ports.exceptions.SheetProposalException;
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

/** Client du Brain pour la proposition de fiche : requête envoyée, réponse lue, pannes traduites. */
class BrainSheetTemplateClientTest {

    private static final String URL = "http://brain:8000/generate/sheet-template";

    private final RestTemplate restTemplate = mock(RestTemplate.class);
    private final BrainSheetTemplateClient client = new BrainSheetTemplateClient(restTemplate, "http://brain:8000");

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void propose_envoieLaFicheLesReglesEtLesChampsExistants_etLitLesChamps() {
        Map<String, Object> listField = new LinkedHashMap<>();
        listField.put("name", "Caractéristiques");
        listField.put("type", "KEY_VALUE_LIST");
        listField.put("labels", Arrays.asList("Force", null, 3));
        listField.put("source", "Combat");
        Map<String, Object> bareField = new LinkedHashMap<>();
        bareField.put("name", "Classe");
        when(restTemplate.postForObject(eq(URL), any(), eq(Map.class))).thenReturn(Map.of(
                "fields", Arrays.asList(listField, bareField, "pas un objet", Map.of("type", "TEXT"))));

        List<Candidate> candidates = client.propose(
                SheetKind.ENEMY, "Nimble", Map.of("Combat", "Les PV…"), List.of("Butin"));

        ArgumentCaptor<HttpEntity> sent = ArgumentCaptor.forClass(HttpEntity.class);
        verify(restTemplate).postForObject(eq(URL), sent.capture(), eq(Map.class));
        assertThat((Map<String, Object>) sent.getValue().getBody())
                .containsEntry("sheet", "enemy")
                .containsEntry("system_name", "Nimble")
                .containsEntry("sections", Map.of("Combat", "Les PV…"))
                .containsEntry("existing_fields", List.of("Butin"));
        assertThat(candidates).containsExactly(
                new Candidate("Caractéristiques", "KEY_VALUE_LIST", List.of("Force", "3"), "Combat"),
                new Candidate("Classe", null, List.of(), ""));
    }

    @Test
    void propose_tolereLesValeursAbsentes() {
        when(restTemplate.postForObject(eq(URL), any(), eq(Map.class))).thenReturn(Map.of("autre", "chose"));

        assertThat(client.propose(SheetKind.NPC, null, null, null)).isEmpty();
    }

    @Test
    void propose_traduitLesPannesDuBrain() {
        when(restTemplate.postForObject(eq(URL), any(), eq(Map.class)))
                .thenThrow(new ResourceAccessException("timeout"));
        assertThatThrownBy(() -> client.propose(SheetKind.CHARACTER, "X", Map.of(), List.of()))
                .isInstanceOf(SheetProposalException.class).hasMessageContaining("injoignable");

        when(restTemplate.postForObject(eq(URL), any(), eq(Map.class)))
                .thenThrow(HttpServerErrorException.create(HttpStatus.BAD_GATEWAY, "Bad Gateway", null,
                        "{\"detail\":\"clé refusée\"}".getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8));
        assertThatThrownBy(() -> client.propose(SheetKind.CHARACTER, "X", Map.of(), List.of()))
                .isInstanceOf(SheetProposalException.class).hasMessageContaining("HTTP 502").hasMessageContaining("clé refusée");

        when(restTemplate.postForObject(eq(URL), any(), eq(Map.class))).thenThrow(new IllegalStateException("boum"));
        assertThatThrownBy(() -> client.propose(SheetKind.CHARACTER, "X", Map.of(), List.of()))
                .isInstanceOf(SheetProposalException.class).hasMessageContaining("inattendue");

        when(restTemplate.postForObject(eq(URL), any(), eq(Map.class))).thenReturn(null);
        assertThatThrownBy(() -> client.propose(SheetKind.CHARACTER, "X", Map.of(), List.of()))
                .isInstanceOf(SheetProposalException.class).hasMessageContaining("vide");
    }
}
