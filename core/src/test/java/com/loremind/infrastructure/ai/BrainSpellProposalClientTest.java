package com.loremind.infrastructure.ai;

import com.loremind.domain.gamesystemcontext.ports.SpellProposer.SpellCandidate;
import com.loremind.domain.gamesystemcontext.ports.SpellProposer.SpellField;
import com.loremind.domain.gamesystemcontext.ports.exceptions.SpellProposalException;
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

/** Client du Brain pour le relevé de sorts : requête envoyée, réponse lue, pannes traduites. */
class BrainSpellProposalClientTest {

    private static final String URL = "http://brain:8000/generate/spell-extraction";

    private final RestTemplate restTemplate = mock(RestTemplate.class);
    private final BrainSpellProposalClient client = new BrainSpellProposalClient(restTemplate, "http://brain:8000");

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void extract_envoieLeTexteEtLesChamps_etLitLesSorts() {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("Portée", "18 m");
        values.put("Coût", 1);
        values.put("Vide", null);
        Map<String, Object> full = new LinkedHashMap<>();
        full.put("name", "Éclair de givre");
        full.put("level", 1);
        full.put("school", "Évocation");
        full.put("description", "Un trait de givre.");
        full.put("values", values);
        full.put("excerpt", "Un trait de givre frappe une cible");
        Map<String, Object> bare = new LinkedHashMap<>();
        bare.put("name", "Voile");
        bare.put("values", "pas un objet");
        when(restTemplate.postForObject(eq(URL), any(), eq(Map.class))).thenReturn(Map.of(
                "spells", Arrays.asList(full, bare, "pas un objet")));

        List<SpellCandidate> candidates = client.extract("Brumes", "Magie", "Le texte.",
                List.of(new SpellField("Portée", false), new SpellField("Coût", true)), List.of("Bouclier"));

        ArgumentCaptor<HttpEntity> sent = ArgumentCaptor.forClass(HttpEntity.class);
        verify(restTemplate).postForObject(eq(URL), sent.capture(), eq(Map.class));
        assertThat((Map<String, Object>) sent.getValue().getBody())
                .containsEntry("system_name", "Brumes")
                .containsEntry("section_title", "Magie")
                .containsEntry("text", "Le texte.")
                .containsEntry("fields", List.of(Map.of("name", "Portée", "type", "TEXT"),
                        Map.of("name", "Coût", "type", "NUMBER")))
                .containsEntry("avoid", List.of("Bouclier"));
        assertThat(candidates).containsExactly(
                new SpellCandidate("Éclair de givre", "1", "Évocation", "Un trait de givre.",
                        Map.of("Portée", "18 m", "Coût", "1"), "Un trait de givre frappe une cible"),
                new SpellCandidate("Voile", "", "", "", Map.of(), ""));
    }

    @Test
    void extract_tolereLesValeursAbsentes() {
        when(restTemplate.postForObject(eq(URL), any(), eq(Map.class))).thenReturn(Map.of("autre", "chose"));

        assertThat(client.extract(null, null, null, null, null)).isEmpty();
    }

    @Test
    void extract_traduitLesPannesDuBrain() {
        when(restTemplate.postForObject(eq(URL), any(), eq(Map.class)))
                .thenThrow(new ResourceAccessException("timeout"))
                .thenThrow(HttpServerErrorException.create(HttpStatus.BAD_GATEWAY, "Bad Gateway", null,
                        "{\"detail\":\"fournisseur saturé\"}".getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8))
                .thenThrow(new IllegalStateException("imprévu"))
                .thenReturn(null);

        assertThatThrownBy(() -> client.extract("Brumes", "Magie", "x", List.of(), List.of()))
                .isInstanceOf(SpellProposalException.class).hasMessageContaining("injoignable");
        assertThatThrownBy(() -> client.extract("Brumes", "Magie", "x", List.of(), List.of()))
                .isInstanceOf(SpellProposalException.class).hasMessageContaining("HTTP 502")
                .hasMessageContaining("fournisseur saturé");
        assertThatThrownBy(() -> client.extract("Brumes", "Magie", "x", List.of(), List.of()))
                .isInstanceOf(SpellProposalException.class).hasMessageContaining("inattendue");
        assertThatThrownBy(() -> client.extract("Brumes", "Magie", "x", List.of(), List.of()))
                .isInstanceOf(SpellProposalException.class).hasMessageContaining("vide");
    }
}
