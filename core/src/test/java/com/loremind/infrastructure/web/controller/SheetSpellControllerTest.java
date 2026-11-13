package com.loremind.infrastructure.web.controller;

import com.loremind.application.gamesystemcontext.SpellCatalogService;
import com.loremind.application.gamesystemcontext.SpellCatalogService.SpellData;
import com.loremind.domain.campaigncontext.Campaign;
import com.loremind.domain.campaigncontext.bestiary.Enemy;
import com.loremind.domain.campaigncontext.ports.CampaignRepository;
import com.loremind.domain.campaigncontext.ports.EnemyRepository;
import com.loremind.domain.gamesystemcontext.GameSystem;
import com.loremind.domain.gamesystemcontext.Spell;
import com.loremind.domain.gamesystemcontext.ports.GameSystemRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Les sorts connus d'une fiche de bout en bout (contrôleur, service, base) : ils se lisent,
 * se remplacent dans l'ordre choisi, et ne gardent que des sorts qui existent.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class SheetSpellControllerTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private GameSystemRepository gameSystemRepository;
    @Autowired private CampaignRepository campaignRepository;
    @Autowired private EnemyRepository enemyRepository;
    @Autowired private SpellCatalogService spellCatalogService;

    private String url;
    private String frost;
    private String veil;

    @BeforeEach
    void sheetAndCatalogue() {
        String systemId = gameSystemRepository.save(GameSystem.builder().name("Brumes").build()).getId();
        List<Spell> spells = spellCatalogService.replace(systemId, List.of(), List.of(
                new SpellData(null, "Éclair de givre", "1", null, null, null),
                new SpellData(null, "Voile de brume", "1", null, null, null))).spells();
        frost = spells.get(0).getId();
        veil = spells.get(1).getId();
        String campaignId = campaignRepository.save(
                Campaign.builder().name("Carnac").description("").gameSystemId(systemId).build()).getId();
        String enemyId = enemyRepository.save(Enemy.builder().name("Sorcier des brumes").campaignId(campaignId).build()).getId();
        url = "/api/sheet-spells/enemy/" + enemyId;
    }

    @Test
    void uneFicheSansSortRenvoieUneListeVide() throws Exception {
        mockMvc.perform(get(url))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.spellIds.length()").value(0));
    }

    @Test
    void lesSortsConnusSeRemplacentDansLOrdreChoisi_etSeRelisent() throws Exception {
        mockMvc.perform(put(url).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"spellIds\":[\"%s\",\"%s\",\"999999\",\"%s\"]}".formatted(veil, frost, veil)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.spellIds.length()").value(2))
                .andExpect(jsonPath("$.spellIds[0]").value(veil))
                .andExpect(jsonPath("$.spellIds[1]").value(frost));

        // Second envoi : il remplace le premier.
        mockMvc.perform(put(url).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"spellIds\":[\"%s\"]}".formatted(frost)))
                .andExpect(status().isOk());
        mockMvc.perform(get(url))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.spellIds.length()").value(1))
                .andExpect(jsonPath("$.spellIds[0]").value(frost));
    }

    @Test
    void uneFicheOuUnTypeInconnu_donneUne400() throws Exception {
        mockMvc.perform(get("/api/sheet-spells/enemy/999999")).andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/sheet-spells/dragon/1")).andExpect(status().isBadRequest());
        mockMvc.perform(put("/api/sheet-spells/npc/999999").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"spellIds\":[]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").exists());
    }
}
