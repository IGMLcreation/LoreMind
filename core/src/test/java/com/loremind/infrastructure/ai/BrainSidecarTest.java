package com.loremind.infrastructure.ai;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Journal du Brain en application de bureau : sa sortie est écrite dans un fichier
 * borné, à côté du journal du Core. Sans fichier configuré, elle reste héritée.
 */
class BrainSidecarTest {

    @TempDir
    Path home;

    @Test
    void pasDeFichierConfigure_laSortieResteHeritee() {
        assertThat(BrainSidecar.prepareLogFile(null, 100)).isNull();
        assertThat(BrainSidecar.prepareLogFile("  ", 100)).isNull();
    }

    @Test
    void creeLeDossierDuJournal() {
        Path target = home.resolve("logs").resolve("brain.log");

        File logFile = BrainSidecar.prepareLogFile(target.toString(), 100);

        assertThat(logFile).isEqualTo(target.toFile());
        assertThat(target.getParent()).isDirectory();
        assertThat(target).doesNotExist();
    }

    @Test
    void journalSousLaLimite_estConservePourEtreComplete() throws IOException {
        Path target = home.resolve("brain.log");
        Files.writeString(target, "ligne precedente\n");

        File logFile = BrainSidecar.prepareLogFile(target.toString(), 100);

        assertThat(logFile).isEqualTo(target.toFile());
        assertThat(target).hasContent("ligne precedente\n");
        assertThat(home.resolve("brain.log.1")).doesNotExist();
    }

    @Test
    void journalTropGros_estArchiveEtLArchivePrecedenteRemplacee() throws IOException {
        Path target = home.resolve("brain.log");
        Path archive = home.resolve("brain.log.1");
        Files.writeString(target, "x".repeat(101));
        Files.writeString(archive, "ancienne archive");

        File logFile = BrainSidecar.prepareLogFile(target.toString(), 100);

        assertThat(logFile).isEqualTo(target.toFile());
        assertThat(target).doesNotExist();
        assertThat(archive).hasContent("x".repeat(101));
    }

    @Test
    void journalInutilisable_laSortieResteHeritee() throws IOException {
        // Le « dossier » du journal est en réalité un fichier : impossible de le créer.
        Path blocker = home.resolve("logs");
        Files.writeString(blocker, "pas un dossier");

        assertThat(BrainSidecar.prepareLogFile(blocker.resolve("brain.log").toString(), 100)).isNull();
    }
}
