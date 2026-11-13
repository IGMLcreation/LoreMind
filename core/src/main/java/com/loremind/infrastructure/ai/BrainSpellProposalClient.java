package com.loremind.infrastructure.ai;

import com.loremind.domain.gamesystemcontext.ports.SpellProposer;
import com.loremind.domain.gamesystemcontext.ports.exceptions.SpellProposalException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.client.RestTemplate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Adapter de sortie : relevé des sorts dans un morceau de règles via le Brain
 * ({@code POST /generate/spell-extraction}, one-shot).
 */
@Component
public class BrainSpellProposalClient implements SpellProposer {

    private static final String PATH = "/generate/spell-extraction";

    private final RestTemplate restTemplate;
    private final String baseUrl;

    public BrainSpellProposalClient(RestTemplate restTemplate, @Value("${brain.base-url}") String baseUrl) {
        this.restTemplate = restTemplate;
        this.baseUrl = baseUrl;
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<SpellCandidate> extract(String systemName, String sectionTitle, String text,
                                        List<SpellField> fields, List<String> avoid) {
        List<Map<String, String>> fieldDtos = new ArrayList<>();
        for (SpellField field : fields == null ? List.<SpellField>of() : fields) {
            Map<String, String> dto = new LinkedHashMap<>();
            dto.put("name", field.name());
            dto.put("type", field.number() ? "NUMBER" : "TEXT");
            fieldDtos.add(dto);
        }
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("system_name", nz(systemName));
        req.put("section_title", nz(sectionTitle));
        req.put("text", nz(text));
        req.put("fields", fieldDtos);
        req.put("avoid", avoid == null ? List.of() : avoid);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        Map<String, Object> resp;
        try {
            resp = restTemplate.postForObject(baseUrl + PATH, new HttpEntity<>(req, headers), Map.class);
        } catch (ResourceAccessException e) {
            throw new SpellProposalException("Le Brain est injoignable (timeout ou arrêté).", e);
        } catch (RestClientResponseException e) {
            throw new SpellProposalException(
                    "Le Brain a répondu HTTP " + e.getStatusCode().value() + " : " + e.getResponseBodyAsString(), e);
        } catch (Exception e) {
            throw new SpellProposalException("Erreur inattendue lors de l'appel au Brain.", e);
        }
        if (resp == null) throw new SpellProposalException("Le Brain a renvoyé une réponse vide.");
        return parse(resp);
    }

    /** Lecture tolérante : une entrée mal formée est ignorée, la vérification est faite en amont. */
    static List<SpellCandidate> parse(Map<String, Object> resp) {
        List<SpellCandidate> out = new ArrayList<>();
        if (!(resp.get("spells") instanceof List<?> spells)) return out;
        for (Object entry : spells) {
            if (!(entry instanceof Map<?, ?> spell)) continue;
            Map<String, String> values = new LinkedHashMap<>();
            if (spell.get("values") instanceof Map<?, ?> raw) {
                raw.forEach((key, value) -> {
                    if (key != null && value != null) values.put(key.toString(), value.toString());
                });
            }
            out.add(new SpellCandidate(text(spell.get("name")), text(spell.get("level")), text(spell.get("school")),
                    text(spell.get("description")), values, text(spell.get("excerpt"))));
        }
        return out;
    }

    private static String text(Object value) {
        return value == null ? "" : value.toString();
    }

    private static String nz(String value) {
        return value == null ? "" : value;
    }
}
