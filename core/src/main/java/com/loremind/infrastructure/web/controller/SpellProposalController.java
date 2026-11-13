package com.loremind.infrastructure.web.controller;

import com.loremind.application.gamesystemcontext.SpellProposalService;
import com.loremind.application.gamesystemcontext.SpellProposalService.Proposal;
import com.loremind.domain.gamesystemcontext.ports.exceptions.SpellProposalException;
import com.loremind.infrastructure.web.dto.shared.TemplateFieldDTO;
import com.loremind.infrastructure.web.mapper.TemplateFieldMapper;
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
import java.util.Map;

/**
 * Proposition de sorts à partir des règles d'un système : l'IA relève les sorts décrits dans
 * UN morceau de règles. Rien n'est enregistré : l'éditeur ajoute au catalogue les sorts que
 * l'utilisateur coche, puis celui-ci enregistre le système comme d'habitude.
 *
 * <p>{@code POST /api/game-systems/spell-proposal} → {@code {spells: [...], dropped}} ; 400 si
 * le texte est vide ou trop long, 502 si l'IA est indisponible. Le corps porte le texte tel
 * qu'affiché (enregistré ou non), d'où l'absence d'identifiant de système. L'écran découpe les
 * règles et appelle une fois par morceau : il peut ainsi montrer l'avancement et s'arrêter.</p>
 */
@RestController
@RequestMapping("/api/game-systems/spell-proposal")
public class SpellProposalController {

    private static final Logger log = LoggerFactory.getLogger(SpellProposalController.class);

    public record ProposalRequest(String systemName, String sectionTitle, String text,
                                  List<TemplateFieldDTO> fields, List<String> avoid) {}

    /** {@code excerpt} : passage des règles retrouvé mot pour mot dans le texte envoyé. */
    public record SpellDto(String name, String level, String school, String description,
                           Map<String, String> values, String excerpt) {}

    /** {@code dropped} : sorts écartés, leur nom ou leur passage ne figurant pas dans le texte. */
    public record ProposalResponse(List<SpellDto> spells, int dropped) {}

    private final SpellProposalService service;
    private final TemplateFieldMapper fieldMapper;

    public SpellProposalController(SpellProposalService service, TemplateFieldMapper fieldMapper) {
        this.service = service;
        this.fieldMapper = fieldMapper;
    }

    @PostMapping
    public ResponseEntity<ProposalResponse> propose(@RequestBody ProposalRequest body) {
        try {
            Proposal proposal = service.propose(body.systemName(), body.sectionTitle(), body.text(),
                    fieldMapper.toDomainList(body.fields()), body.avoid());
            return ResponseEntity.ok(new ProposalResponse(
                    proposal.spells().stream()
                            .map(s -> new SpellDto(s.name(), s.level(), s.school(), s.description(), s.values(), s.excerpt()))
                            .toList(),
                    proposal.dropped()));
        } catch (SpellProposalException e) {
            log.warn("Proposition de sorts échouée : {}", e.getMessage());
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, e.getMessage(), e);
        }
    }
}
