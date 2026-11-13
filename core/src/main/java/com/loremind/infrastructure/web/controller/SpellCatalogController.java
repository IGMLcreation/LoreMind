package com.loremind.infrastructure.web.controller;

import com.loremind.application.gamesystemcontext.SpellCatalogService;
import com.loremind.application.gamesystemcontext.SpellCatalogService.Catalog;
import com.loremind.application.gamesystemcontext.SpellCatalogService.SpellData;
import com.loremind.domain.gamesystemcontext.Spell;
import com.loremind.infrastructure.web.dto.shared.TemplateFieldDTO;
import com.loremind.infrastructure.web.mapper.TemplateFieldMapper;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * Catalogue de sorts d'un système de jeu.
 * <p>
 * {@code GET} le lit ; {@code PUT} le remplace en bloc (modèle de sort + sorts), comme
 * l'écran d'édition d'un système enregistre tout d'un coup. Système inconnu, sort sans nom
 * ou modèle invalide : 400 ({@code GlobalExceptionHandler}).
 */
@RestController
@RequestMapping("/api/game-systems/{gameSystemId}/spells")
public class SpellCatalogController {

    /** Un sort. {@code id} absent à l'envoi = nouveau sort. */
    public record SpellDto(String id, String name, String level, String school, String description,
                           Map<String, String> values) {}

    public record CatalogDto(List<TemplateFieldDTO> template, List<SpellDto> spells) {}

    private final SpellCatalogService service;
    private final TemplateFieldMapper fieldMapper;

    public SpellCatalogController(SpellCatalogService service, TemplateFieldMapper fieldMapper) {
        this.service = service;
        this.fieldMapper = fieldMapper;
    }

    @GetMapping
    public ResponseEntity<CatalogDto> get(@PathVariable String gameSystemId) {
        return ResponseEntity.ok(toDto(service.get(gameSystemId)));
    }

    @PutMapping
    public ResponseEntity<CatalogDto> replace(@PathVariable String gameSystemId, @RequestBody CatalogDto body) {
        List<SpellData> spells = body.spells() == null ? List.of() : body.spells().stream()
                .map(s -> s == null ? null
                        : new SpellData(s.id(), s.name(), s.level(), s.school(), s.description(), s.values()))
                .toList();
        return ResponseEntity.ok(toDto(service.replace(gameSystemId, fieldMapper.toDomainList(body.template()), spells)));
    }

    private CatalogDto toDto(Catalog catalog) {
        return new CatalogDto(fieldMapper.toDTOList(catalog.template()),
                catalog.spells().stream().map(SpellCatalogController::toDto).toList());
    }

    private static SpellDto toDto(Spell s) {
        return new SpellDto(s.getId(), s.getName(), s.getLevel(), s.getSchool(), s.getDescription(), s.getValues());
    }
}
