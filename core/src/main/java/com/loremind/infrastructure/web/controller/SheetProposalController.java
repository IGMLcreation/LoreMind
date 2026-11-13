package com.loremind.infrastructure.web.controller;

import com.loremind.application.gamesystemcontext.SheetTemplateProposalService;
import com.loremind.application.gamesystemcontext.SheetTemplateProposalService.RuleSection;
import com.loremind.domain.gamesystemcontext.SheetKind;
import com.loremind.domain.gamesystemcontext.ports.exceptions.SheetProposalException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/**
 * Proposition d'un modèle de fiche (PJ, PNJ, ennemi) à partir des règles d'un système.
 * Rien n'est enregistré : l'éditeur du système ajoute les champs choisis à son modèle,
 * que l'utilisateur enregistre ensuite comme d'habitude.
 *
 * <p>{@code POST /api/game-systems/sheet-proposal} → {@code {fields: [{name, type, labels, source}]}} ;
 * 400 si la fiche est inconnue ou si aucune règle n'est fournie, 502 si l'IA est indisponible.
 * Le corps porte les règles telles qu'affichées (enregistrées ou non), d'où l'absence
 * d'identifiant de système : la proposition marche aussi pendant la création.</p>
 */
@RestController
@RequestMapping("/api/game-systems/sheet-proposal")
public class SheetProposalController {

    private static final Logger log = LoggerFactory.getLogger(SheetProposalController.class);

    public record RuleSectionDto(String title, String content) {}

    /** {@code sheet} : {@code character}, {@code npc} ou {@code enemy}. */
    public record ProposalRequest(String sheet, String systemName,
                                  List<RuleSectionDto> sections, List<String> existingFields) {}

    public record FieldDto(String name, String type, List<String> labels, String source) {}

    public record ProposalResponse(List<FieldDto> fields) {}

    private final SheetTemplateProposalService service;

    public SheetProposalController(SheetTemplateProposalService service) {
        this.service = service;
    }

    @PostMapping
    public ResponseEntity<ProposalResponse> propose(@RequestBody ProposalRequest body) {
        SheetKind kind = SheetKind.fromWireName(body.sheet())
                .orElseThrow(() -> new IllegalArgumentException("Fiche inconnue : " + body.sheet()));
        List<RuleSection> rules = (body.sections() == null ? List.<RuleSectionDto>of() : body.sections()).stream()
                .filter(s -> s != null)
                .map(s -> new RuleSection(s.title(), s.content()))
                .toList();
        try {
            List<FieldDto> fields = service.propose(kind, body.systemName(), rules, body.existingFields()).stream()
                    .map(f -> new FieldDto(f.name(), f.type().name(), f.labels(), f.source()))
                    .toList();
            return ResponseEntity.ok(new ProposalResponse(fields));
        } catch (SheetProposalException e) {
            log.warn("Proposition de fiche ({}) échouée : {}", kind.wireName(), e.getMessage());
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, e.getMessage(), e);
        }
    }
}
