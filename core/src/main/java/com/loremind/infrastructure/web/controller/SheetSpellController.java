package com.loremind.infrastructure.web.controller;

import com.loremind.application.gamesystemcontext.SheetSpellService;
import com.loremind.domain.gamesystemcontext.SheetKind;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Sorts connus d'une fiche : {@code GET} les lit, {@code PUT} les remplace.
 * {@code sheet} vaut {@code character}, {@code npc} ou {@code enemy}. Fiche inconnue ou type
 * inconnu : 400 ({@code GlobalExceptionHandler}).
 */
@RestController
@RequestMapping("/api/sheet-spells/{sheet}/{ownerId}")
public class SheetSpellController {

    /** Identifiants de sorts du catalogue du système, dans l'ordre choisi. */
    public record SheetSpellsDto(List<String> spellIds) {}

    private final SheetSpellService service;

    public SheetSpellController(SheetSpellService service) {
        this.service = service;
    }

    @GetMapping
    public ResponseEntity<SheetSpellsDto> get(@PathVariable String sheet, @PathVariable String ownerId) {
        return ResponseEntity.ok(new SheetSpellsDto(service.spellIds(kind(sheet), ownerId)));
    }

    @PutMapping
    public ResponseEntity<SheetSpellsDto> replace(@PathVariable String sheet, @PathVariable String ownerId,
                                                  @RequestBody SheetSpellsDto body) {
        return ResponseEntity.ok(new SheetSpellsDto(service.replace(kind(sheet), ownerId, body.spellIds())));
    }

    private static SheetKind kind(String sheet) {
        return SheetKind.fromWireName(sheet)
                .orElseThrow(() -> new IllegalArgumentException("Fiche inconnue : " + sheet));
    }
}
