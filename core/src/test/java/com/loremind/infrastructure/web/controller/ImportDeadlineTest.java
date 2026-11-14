package com.loremind.infrastructure.web.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.loremind.application.campaigncontext.CampaignImportService;
import com.loremind.application.gamesystemcontext.GameSystemService;
import com.loremind.domain.campaigncontext.generation.CampaignImportProgress;
import com.loremind.domain.gamesystemcontext.RulesImportProgress;
import com.loremind.infrastructure.web.mapper.GameSystemMapper;
import com.loremind.infrastructure.web.mapper.TemplateFieldMapper;
import org.junit.jupiter.api.Test;
import org.springframework.core.task.TaskExecutor;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Durée maximale d'un import streamé : le navigateur doit recevoir un évènement
 * {@code error} lisible, pas une coupure brute du flux (« Error in input stream »), et
 * l'import amont doit s'arrêter. Contrôleurs montés à la main avec une durée nulle :
 * l'échéance est dépassée dès le premier évènement.
 */
class ImportDeadlineTest {

    /** Exécuteur synchrone : la tâche d'import tourne dans le thread de la requête. */
    private final TaskExecutor inlineExecutor = Runnable::run;
    private final MockMultipartFile pdf = new MockMultipartFile(
            "file", "livre.pdf", "application/pdf", new byte[]{1, 2, 3});

    @Test
    void rulesImport_pastTheMaximumDuration_tellsTheBrowserAndStopsTheImport() throws Exception {
        GameSystemService service = mock(GameSystemService.class);
        AtomicBoolean upstreamStopped = new AtomicBoolean(false);
        doAnswer(inv -> {
            Consumer<RulesImportProgress> onProgress = inv.getArgument(2);
            Runnable onHeartbeat = inv.getArgument(3);
            // Le premier évènement dépasse l'échéance : l'exception remonte au flux amont.
            assertThrows(RuntimeException.class,
                    () -> onProgress.accept(new RulesImportProgress(1, 4, 29, 0, List.of("Combat"))));
            assertThrows(RuntimeException.class, onHeartbeat::run);
            upstreamStopped.set(true);
            return null;
        }).when(service).importRulesFromPdfStreaming(any(), any(), any(), any(), any(), any(), any());
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new GameSystemController(
                service, mock(GameSystemMapper.class), mock(TemplateFieldMapper.class),
                inlineExecutor, new ObjectMapper(), 0)).build();

        MvcResult result = mockMvc.perform(multipart("/api/game-systems/import-rules/stream").file(pdf))
                .andExpect(request().asyncStarted())
                .andReturn();

        mockMvc.perform(asyncDispatch(result))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("event:error")))
                .andExpect(content().string(containsString("durée maximale")))
                .andExpect(content().string(not(containsString("event:progress"))));
        assertTrue(upstreamStopped.get());
    }

    @Test
    void campaignImport_pastTheMaximumDuration_tellsTheBrowserAndStopsTheImport() throws Exception {
        CampaignImportService service = mock(CampaignImportService.class);
        AtomicBoolean upstreamStopped = new AtomicBoolean(false);
        doAnswer(inv -> {
            Consumer<CampaignImportProgress> onProgress = inv.getArgument(2);
            Consumer<String> onStatus = inv.getArgument(4);
            assertThrows(RuntimeException.class,
                    () -> onProgress.accept(new CampaignImportProgress(1, 4, 0, 0, 0, 0, 0, 0)));
            assertThrows(RuntimeException.class, () -> onStatus.accept("nouvel essai"));
            upstreamStopped.set(true);
            return null;
        }).when(service).importStructureStreaming(any(), any(), any(), any(), any(), any(), any());
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new CampaignImportController(
                service, inlineExecutor, new ObjectMapper(), 0)).build();

        MvcResult result = mockMvc.perform(multipart("/api/campaigns/12/import-structure/stream").file(pdf))
                .andExpect(request().asyncStarted())
                .andReturn();

        mockMvc.perform(asyncDispatch(result))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("event:error")))
                .andExpect(content().string(containsString("durée maximale")));
        assertTrue(upstreamStopped.get());
    }

    @Test
    void deadline_isNotReachedWithinTheAllowedDuration() {
        ImportDeadline deadline = new ImportDeadline(14_400);
        assertFalse(deadline.expired());
        // Le délai de l'emitter reste au-delà de l'échéance : il ne sert qu'en dernier recours.
        assertTrue(deadline.emitterTimeoutMs() > 14_400_000L);
        assertTrue(deadline.message().contains("4 h"));
    }

    @Test
    void deadline_messageGivesShortDurationsInMinutes() {
        assertTrue(new ImportDeadline(1_800).message().contains("30 min"));
        assertTrue(new ImportDeadline(-5).expired());
        assertEquals(new ImportDeadline(0).emitterTimeoutMs(), new ImportDeadline(-5).emitterTimeoutMs());
    }
}
