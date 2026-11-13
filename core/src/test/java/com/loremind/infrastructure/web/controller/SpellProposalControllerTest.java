package com.loremind.infrastructure.web.controller;

import com.loremind.application.gamesystemcontext.SpellProposalService;
import com.loremind.application.gamesystemcontext.SpellProposalService.Proposal;
import com.loremind.application.gamesystemcontext.SpellProposalService.ProposedSpell;
import com.loremind.domain.gamesystemcontext.ports.exceptions.SpellProposalException;
import com.loremind.domain.shared.template.FieldType;
import com.loremind.domain.shared.template.TemplateField;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class SpellProposalControllerTest {

    private static final String URL = "/api/game-systems/spell-proposal";
    private static final String BODY = """
            {"systemName":"Brumes","sectionTitle":"Magie","text":"Le texte des règles.",
             "fields":[{"name":"Portée","type":"TEXT"},{"name":"Coût","type":"NUMBER"}],"avoid":["Bouclier"]}
            """;

    @Autowired private MockMvc mockMvc;
    @MockitoBean private SpellProposalService service;

    @Test
    @SuppressWarnings("unchecked")
    void propose_renvoieLesSortsVerifiesEtLeNombreDEcartes() throws Exception {
        when(service.propose(eq("Brumes"), eq("Magie"), eq("Le texte des règles."), any(), eq(List.of("Bouclier"))))
                .thenReturn(new Proposal(List.of(new ProposedSpell("Éclair de givre", "1", "Évocation",
                        "Un trait de givre.", Map.of("Portée", "18 m"), "Un trait de givre frappe une cible")), 2));

        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dropped").value(2))
                .andExpect(jsonPath("$.spells.length()").value(1))
                .andExpect(jsonPath("$.spells[0].name").value("Éclair de givre"))
                .andExpect(jsonPath("$.spells[0].level").value("1"))
                .andExpect(jsonPath("$.spells[0].school").value("Évocation"))
                .andExpect(jsonPath("$.spells[0].description").value("Un trait de givre."))
                .andExpect(jsonPath("$.spells[0].values.Portée").value("18 m"))
                .andExpect(jsonPath("$.spells[0].excerpt").value("Un trait de givre frappe une cible"));

        ArgumentCaptor<List<TemplateField>> fields = ArgumentCaptor.forClass(List.class);
        verify(service).propose(any(), any(), any(), fields.capture(), any());
        assertThat(fields.getValue()).extracting(TemplateField::getName, TemplateField::getType)
                .containsExactly(org.assertj.core.api.Assertions.tuple("Portée", FieldType.TEXT),
                        org.assertj.core.api.Assertions.tuple("Coût", FieldType.NUMBER));
    }

    @Test
    void propose_texteRefuse_donneUne400() throws Exception {
        when(service.propose(any(), any(), any(), any(), any()))
                .thenThrow(new IllegalArgumentException("Aucun texte de règles à lire."));

        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content("{\"text\":\" \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Aucun texte de règles à lire."));
    }

    @Test
    void propose_iaIndisponible_donneUne502() throws Exception {
        when(service.propose(any(), any(), any(), any(), any()))
                .thenThrow(new SpellProposalException("Le Brain est injoignable (timeout ou arrêté)."));

        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isBadGateway());
    }
}
