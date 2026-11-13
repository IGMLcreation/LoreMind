package com.loremind.infrastructure.web.mapper;

import com.loremind.domain.campaigncontext.structure.ImagePlacement;
import com.loremind.domain.campaigncontext.structure.Arc;
import com.loremind.domain.campaigncontext.structure.ArcType;
import com.loremind.infrastructure.web.dto.campaigncontext.ArcDTO;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Mapper pour convertir entre Arc (entité de domaine) et ArcDTO.
 */
@Component
public class ArcMapper {

    public ArcDTO toDTO(Arc arc) {
        if (arc == null) {
            return null;
        }

        ArcDTO dto = new ArcDTO();
        dto.setId(arc.getId());
        dto.setName(arc.getName());
        dto.setDescription(arc.getDescription());
        dto.setCampaignId(arc.getCampaignId());
        dto.setOrder(arc.getOrder());
        dto.setType(arc.getType() != null ? arc.getType().name() : ArcType.LINEAR.name());
        dto.setIcon(arc.getIcon());
        dto.setThemes(arc.getThemes());
        dto.setStakes(arc.getStakes());
        dto.setGmNotes(arc.getGmNotes());
        dto.setRewards(arc.getRewards());
        dto.setResolution(arc.getResolution());
        dto.setHiddenTruth(arc.getHiddenTruth());
        dto.setHooks(arc.getHooks());
        dto.setRelatedPageIds(copyList(arc.getRelatedPageIds()));
        dto.setIllustrationImageIds(copyList(arc.getIllustrationImageIds()));
        dto.setIllustrationPlacements(ImagePlacement.sanitize(arc.getIllustrationPlacements(),
                arc.getIllustrationImageIds()));
        return dto;
    }

    public Arc toDomain(ArcDTO dto) {
        if (dto == null) {
            return null;
        }

        return Arc.builder()
                .id(dto.getId())
                .name(dto.getName())
                .description(dto.getDescription())
                .campaignId(dto.getCampaignId())
                .order(dto.getOrder())
                .type(parseType(dto.getType()))
                .icon(dto.getIcon())
                .themes(dto.getThemes())
                .stakes(dto.getStakes())
                .gmNotes(dto.getGmNotes())
                .rewards(dto.getRewards())
                .resolution(dto.getResolution())
                .hiddenTruth(dto.getHiddenTruth())
                .hooks(dto.getHooks())
                .relatedPageIds(copyList(dto.getRelatedPageIds()))
                .illustrationImageIds(copyList(dto.getIllustrationImageIds()))
                .illustrationPlacements(ImagePlacement.sanitize(dto.getIllustrationPlacements(),
                        dto.getIllustrationImageIds()))
                .build();
    }

    /**
     * Copie sécurisée d'une liste (gère le cas null).
     * Ceci est une méthode utilitaire privée pour éviter la duplication de code.
     */
    private <T> ArrayList<T> copyList(List<T> source) {
        return source != null ? new ArrayList<>(source) : new ArrayList<>();
    }

    /** Parse tolérant : null/blank/inconnu => LINEAR (rétro-compatibilité). */
    private ArcType parseType(String raw) {
        if (raw == null || raw.isBlank()) return ArcType.LINEAR;
        try {
            return ArcType.valueOf(raw);
        } catch (IllegalArgumentException ex) {
            return ArcType.LINEAR;
        }
    }
}
