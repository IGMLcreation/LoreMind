package com.loremind.infrastructure.web.controller;

import com.loremind.application.gamesystemcontext.RuleTrainingService;
import com.loremind.application.gamesystemcontext.RuleTrainingService.AdventureInfo;
import com.loremind.application.gamesystemcontext.RuleTrainingService.Options;
import com.loremind.application.gamesystemcontext.RuleTrainingService.SceneInfo;
import com.loremind.application.gamesystemcontext.RuleTrainingService.SectionInfo;
import com.loremind.application.gamesystemcontext.RuleTrainingService.Series;
import com.loremind.application.gamesystemcontext.RuleTrainingService.Status;
import com.loremind.domain.campaigncontext.structure.SceneType;
import com.loremind.domain.gamesystemcontext.RuleDrill;
import com.loremind.domain.gamesystemcontext.RuleDrillReview;
import com.loremind.domain.gamesystemcontext.RuleDrillReview.Verdict;
import com.loremind.domain.gamesystemcontext.ports.exceptions.RuleTrainingException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class RuleTrainingControllerTest {

    private static final String BASE = "/api/campaigns/c1/rule-training";

    @Autowired private MockMvc mockMvc;
    @MockitoBean private RuleTrainingService service;

    @Test
    void options_renvoieLesSectionsEtLesAventures() throws Exception {
        when(service.options("c1")).thenReturn(new Options(Status.READY, "g1", "Brumes",
                List.of(new SectionInfo("Combat", 1200, List.of(SceneType.ENCOUNTER), true)),
                List.of(new AdventureInfo("ch1", "a1", "Le prieuré", false,
                        List.of(new SceneInfo("s1", "La crypte", SceneType.ENCOUNTER))))));

        mockMvc.perform(get(BASE + "/options"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("READY"))
                .andExpect(jsonPath("$.gameSystemId").value("g1"))
                .andExpect(jsonPath("$.gameSystemName").value("Brumes"))
                .andExpect(jsonPath("$.sections[0].title").value("Combat"))
                .andExpect(jsonPath("$.sections[0].chars").value(1200))
                .andExpect(jsonPath("$.sections[0].suggestedFor[0]").value("ENCOUNTER"))
                .andExpect(jsonPath("$.sections[0].otherLanguage").value(true))
                .andExpect(jsonPath("$.adventures[0].name").value("Le prieuré"))
                .andExpect(jsonPath("$.adventures[0].sideQuest").value(false))
                .andExpect(jsonPath("$.adventures[0].scenes[0].type").value("ENCOUNTER"));
    }

    @Test
    void series_renvoieLesSituationsEtLeNombreDEcartees() throws Exception {
        when(service.prepare("c1", List.of("s1"), List.of("Combat"), List.of("Déjà posée")))
                .thenReturn(new Series("Brumes",
                        List.of(new RuleDrill("s1", "La crypte", "Un joueur frappe.", "Combat",
                                "Une attaque réussit si…", "Jet contre la Garde.")),
                        List.of("Combat"), 2));

        mockMvc.perform(post(BASE + "/series").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sceneIds\":[\"s1\"],\"sectionTitles\":[\"Combat\"],\"avoid\":[\"Déjà posée\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.gameSystemName").value("Brumes"))
                .andExpect(jsonPath("$.drills.length()").value(1))
                .andExpect(jsonPath("$.drills[0].sceneId").value("s1"))
                .andExpect(jsonPath("$.drills[0].sceneName").value("La crypte"))
                .andExpect(jsonPath("$.drills[0].section").value("Combat"))
                .andExpect(jsonPath("$.drills[0].excerpt").value("Une attaque réussit si…"))
                .andExpect(jsonPath("$.drills[0].ruling").value("Jet contre la Garde."))
                .andExpect(jsonPath("$.sections[0]").value("Combat"))
                .andExpect(jsonPath("$.dropped").value(2));
    }

    @Test
    void series_sansRegles_est400_etIaIndisponible_est502AvecLaCause() throws Exception {
        when(service.prepare(any(), any(), any(), any()))
                .thenThrow(new IllegalArgumentException("Ce système de jeu n'a pas encore de règles."));
        mockMvc.perform(post(BASE + "/series").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Ce système de jeu n'a pas encore de règles."));

        doThrow(new RuleTrainingException("Le Brain est injoignable (timeout ou arrêté)."))
                .when(service).prepare(any(), any(), any(), any());
        mockMvc.perform(post(BASE + "/series").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error").value("Le Brain est injoignable (timeout ou arrêté)."));
    }

    @Test
    void review_renvoieLeVerdict_etTraduitLaPanne() throws Exception {
        String body = "{\"section\":\"Combat\",\"situation\":\"S\",\"excerpt\":\"E\",\"ruling\":\"R\",\"answer\":\"A\"}";
        when(service.review("c1", "Combat", "S", "E", "R", "A"))
                .thenReturn(new RuleDrillReview(Verdict.PARTIAL, "Il manque la Garde."));
        mockMvc.perform(post(BASE + "/review").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verdict").value("partial"))
                .andExpect(jsonPath("$.feedback").value("Il manque la Garde."));

        when(service.review("c1", "Combat", "S", "E", "R", "A"))
                .thenThrow(new RuleTrainingException("Le Brain a répondu HTTP 502 : clé refusée"));
        mockMvc.perform(post(BASE + "/review").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error").value("Le Brain a répondu HTTP 502 : clé refusée"));
    }
}
