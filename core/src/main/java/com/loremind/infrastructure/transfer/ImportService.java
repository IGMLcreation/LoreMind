package com.loremind.infrastructure.transfer;

import com.loremind.infrastructure.persistence.entity.SheetSpellJpaEntity;
import com.loremind.infrastructure.persistence.jpa.SheetSpellJpaRepository;
import com.loremind.infrastructure.transfer.dto.ContentExport;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.InputStream;
import java.util.Map;

/**
 * Façade d'IMPORT de contenu en mode FUSION.
 * <p>
 * On NE remplace PAS l'existant : chaque entite importee est reinseree avec un
 * NOUVEL id auto-genere, et toutes les references (FK Long et refs faibles
 * String) sont remappees oldId -> newId. Cela permet d'agreger plusieurs exports
 * dans une meme base sans collision, entre Postgres et H2.
 * <p>
 * Algorithme, chaque phase etant portee par un composant dedie :
 * <ol>
 *   <li>{@link ImportArchiveParser} : {@code data.json} -> {@link ContentExport},
 *       binaires gardes en memoire.</li>
 *   <li>{@link ImageImporter} / {@link StoredFileImporter} : reecrit les binaires
 *       sous LEUR CLE D'ORIGINE (pas de remapping de cle) ; skip si la cle existe deja.
 *       L'id de ligne image/fichier est en revanche REMAPPE oldId -> newId (maps
 *       {@link ImportIdMaps#imageMap}/{@link ImportIdMaps#storedFileMap}) pour que les
 *       entites inserees ensuite pointent la bonne image/fichier dans la base cible.</li>
 *   <li>Insertion top-down en construisant les maps de remapping par type
 *       ({@link ImportIdMaps}) : {@link LoreContentInserter} (referentiel lore + systemes),
 *       {@link CampaignContentInserter} (contenu de campagne, quetes legacy comprises),
 *       {@link PlayStateInserter} (etat de jeu).</li>
 *   <li>{@link ImportReferenceRemapper} : 2e passe, remappe les references qui pointent
 *       vers des types inserees plus tard (parentId, defaultNodeId, refs faibles String)
 *       puis re-save.</li>
 * </ol>
 * Les references vers un id absent des maps (ex. relatedPageId hors export) sont
 * CONSERVEES telles quelles (choix : ne pas perdre d'info, ne jamais planter).
 */
@Service
public class ImportService {

    private final ImportArchiveParser archiveParser;
    private final ImageImporter imageImporter;
    private final StoredFileImporter storedFileImporter;
    private final LoreContentInserter loreContentInserter;
    private final CampaignContentInserter campaignContentInserter;
    private final PlayStateInserter playStateInserter;
    private final ImportReferenceRemapper referenceRemapper;
    private final SheetSpellJpaRepository sheetSpellRepo;

    public ImportService(ImportArchiveParser archiveParser,
                         ImageImporter imageImporter,
                         StoredFileImporter storedFileImporter,
                         LoreContentInserter loreContentInserter,
                         CampaignContentInserter campaignContentInserter,
                         PlayStateInserter playStateInserter,
                         ImportReferenceRemapper referenceRemapper,
                         SheetSpellJpaRepository sheetSpellRepo) {
        this.archiveParser = archiveParser;
        this.imageImporter = imageImporter;
        this.storedFileImporter = storedFileImporter;
        this.loreContentInserter = loreContentInserter;
        this.campaignContentInserter = campaignContentInserter;
        this.playStateInserter = playStateInserter;
        this.referenceRemapper = referenceRemapper;
        this.sheetSpellRepo = sheetSpellRepo;
    }

    @Transactional
    public ImportResult importZip(InputStream zipStream) {
        // 1. Parse du zip.
        ImportArchiveParser.ParsedArchive archive = archiveParser.parse(zipStream);
        ContentExport export = archive.export();

        ImportResult.Builder result = new ImportResult.Builder();
        ImportIdMaps maps = new ImportIdMaps();

        // 2. Reecriture des images + fichiers (cle preservee) + remap des ids (image/fichier)
        //    dans maps, consomme par les inserters ci-dessous.
        imageImporter.importImages(export, archive.imageBinaries(), maps, result);
        storedFileImporter.importFiles(export, archive.fileBinaries(), maps, result);

        // 3. Insertion top-down + maps de remapping.
        loreContentInserter.insert(export, maps, result);
        campaignContentInserter.insert(export, maps, result);
        playStateInserter.insert(export, maps, result);
        insertSheetSpells(export, maps);

        // 4. 2e passe de remapping.
        referenceRemapper.remap(maps);

        return result.build();
    }

    /**
     * Sorts connus des fiches : chaque lien est remappé vers la fiche et le sort importés. Un
     * lien dont la fiche ou le sort n'est pas dans le bundle est laissé de côté.
     */
    private void insertSheetSpells(ContentExport export, ImportIdMaps maps) {
        if (export.sheetSpells() == null) return;
        for (ContentExport.SheetSpellDto d : export.sheetSpells()) {
            if (d == null || d.ownerType() == null) continue;
            Map<Long, Long> owners = switch (d.ownerType()) {
                case "character" -> maps.characterMap;
                case "npc" -> maps.npcMap;
                case "enemy" -> maps.enemyMap;
                default -> null;
            };
            Long ownerId = owners == null ? null : owners.get(d.ownerId());
            Long spellId = maps.spellMap.get(d.spellId());
            if (ownerId == null || spellId == null) continue;
            sheetSpellRepo.save(SheetSpellJpaEntity.builder()
                    .ownerType(d.ownerType()).ownerId(ownerId).spellId(spellId).order(d.order())
                    .build());
        }
    }
}
