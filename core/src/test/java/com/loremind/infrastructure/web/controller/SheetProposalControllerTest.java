package com.loremind.infrastructure.web.controller;

import com.loremind.domain.gamesystemcontext.SheetKind;
import com.loremind.domain.gamesystemcontext.ports.SheetTemplateAdvisor;
import com.loremind.domain.gamesystemcontext.ports.SheetTemplateAdvisor.Candidate;
import com.loremind.domain.gamesystemcontext.ports.exceptions.SheetProposalException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class SheetProposalControllerTest {

    private static final String URL = "/api/game-systems/sheet-proposal";

    @Autowired private MockMvc mockMvc;
    @MockitoBean private SheetTemplateAdvisor advisor;

    private static final String BODY = """
            {"sheet":"enemy","systemName":"Nimble",
             "sections":[{"title":"Monstres","content":"Chaque créature a des PV et une défense."}, null],
             "existingFields":["Butin"]}""";

    @Test
    void propose_renvoieLesChampsTries() throws Exception {
        when(advisor.propose(eq(SheetKind.ENEMY), eq("Nimble"), anyMap(), eq(List.of("Butin")))).thenReturn(List.of(
                new Candidate("Défenses", "KEY_VALUE_LIST", List.of("Armure", "Esquive"), "Monstres"),
                new Candidate("Niveau", "NUMBER", List.of(), "Monstres"),
                new Candidate("Points de vie", "NUMBER", List.of(), "Ailleurs")));

        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fields.length()").value(2))
                .andExpect(jsonPath("$.fields[0].name").value("Défenses"))
                .andExpect(jsonPath("$.fields[0].type").value("KEY_VALUE_LIST"))
                .andExpect(jsonPath("$.fields[0].labels[1]").value("Esquive"))
                .andExpect(jsonPath("$.fields[0].source").value("Monstres"))
                .andExpect(jsonPath("$.fields[1].name").value("Points de vie"))
                .andExpect(jsonPath("$.fields[1].source").value(""));
    }

    @Test
    void propose_ficheInconnueOuSansRegle_est400() throws Exception {
        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sheet\":\"dragon\",\"sections\":[{\"title\":\"Combat\",\"content\":\"x\"}]}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sheet\":\"character\",\"sections\":[{\"title\":\"Combat\",\"content\":\" \"}]}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content("{\"sheet\":\"npc\"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(advisor);
    }

    @Test
    void propose_iaIndisponible_est502AvecLaCause() throws Exception {
        when(advisor.propose(any(), any(), anyMap(), anyList()))
                .thenThrow(new SheetProposalException("Le Brain est injoignable (timeout ou arrêté)."));

        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error").value("Le Brain est injoignable (timeout ou arrêté)."));
    }
}
