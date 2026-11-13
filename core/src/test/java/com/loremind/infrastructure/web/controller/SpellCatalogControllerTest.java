package com.loremind.infrastructure.web.controller;

import com.loremind.domain.gamesystemcontext.GameSystem;
import com.loremind.domain.gamesystemcontext.ports.GameSystemRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Le catalogue de sorts de bout en bout (contrôleur, service, base) : il se lit, se remplace
 * en bloc en gardant les identifiants, et refuse un sort sans nom sans rien modifier.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class SpellCatalogControllerTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private GameSystemRepository gameSystemRepository;

    private String base;

    @BeforeEach
    void system() {
        String id = gameSystemRepository.save(GameSystem.builder().name("Brumes").build()).getId();
        base = "/api/game-systems/" + id + "/spells";
    }

    @Test
    void unSystemeNeufAUnCatalogueVide() throws Exception {
        mockMvc.perform(get(base))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.template.length()").value(0))
                .andExpect(jsonPath("$.spells.length()").value(0));
    }

    @Test
    void leCatalogueSeRemplaceEnBloc_etSeRelit() throws Exception {
        String first = mockMvc.perform(put(base).contentType(MediaType.APPLICATION_JSON).content("""
                        {"template":[{"name":"Portée","type":"TEXT"},{"name":"Coût","type":"NUMBER"}],
                         "spells":[
                           {"name":"Éclair de brume","level":"1","school":"Évocation",
                            "description":"Un trait de brume glacée.","values":{"Portée":"12 m","Coût":"2"}},
                           {"name":"Voile"}]}
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.template[1].name").value("Coût"))
                .andExpect(jsonPath("$.template[1].type").value("NUMBER"))
                .andExpect(jsonPath("$.spells.length()").value(2))
                .andExpect(jsonPath("$.spells[0].name").value("Éclair de brume"))
                .andExpect(jsonPath("$.spells[0].values.Portée").value("12 m"))
                .andReturn().getResponse().getContentAsString();
        String firstId = com.jayway.jsonpath.JsonPath.read(first, "$.spells[0].id");
        String secondId = com.jayway.jsonpath.JsonPath.read(first, "$.spells[1].id");

        // Second envoi : « Voile » passe devant et change de nom, l'éclair disparaît.
        mockMvc.perform(put(base).contentType(MediaType.APPLICATION_JSON).content("""
                        {"template":[{"name":"Portée","type":"TEXT"}],
                         "spells":[{"id":"%s","name":"Voile de brume","school":"Illusion"},{"name":"Nouveau"}]}
                        """.formatted(secondId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.spells[0].id").value(secondId))
                .andExpect(jsonPath("$.spells[0].name").value("Voile de brume"));

        mockMvc.perform(get(base))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.template.length()").value(1))
                .andExpect(jsonPath("$.spells.length()").value(2))
                .andExpect(jsonPath("$.spells[0].id").value(secondId))
                .andExpect(jsonPath("$.spells[0].school").value("Illusion"))
                .andExpect(jsonPath("$.spells[1].name").value("Nouveau"))
                .andExpect(jsonPath("$.spells[?(@.id == '%s')]".formatted(firstId)).isEmpty());
    }

    @Test
    void unSortSansNomOuUnSystemeInconnu_donneUne400() throws Exception {
        mockMvc.perform(put(base).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"template\":[],\"spells\":[{\"name\":\"  \"}]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").exists());
        mockMvc.perform(get("/api/game-systems/999999/spells"))
                .andExpect(status().isBadRequest());
    }
}
