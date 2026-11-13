package com.loremind.infrastructure.ai;

import com.loremind.domain.gamesystemcontext.SheetKind;
import com.loremind.domain.gamesystemcontext.ports.SheetTemplateAdvisor;
import com.loremind.domain.gamesystemcontext.ports.exceptions.SheetProposalException;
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
 * Adapter de sortie : proposition d'un modèle de fiche via le Brain
 * ({@code POST /generate/sheet-template}, one-shot). La langue de l'interface est relayée par
 * l'intercepteur du RestTemplate (en-tête {@code X-User-Language}).
 */
@Component
public class BrainSheetTemplateClient implements SheetTemplateAdvisor {

    private static final String PATH = "/generate/sheet-template";

    private final RestTemplate restTemplate;
    private final String baseUrl;

    public BrainSheetTemplateClient(RestTemplate restTemplate, @Value("${brain.base-url}") String baseUrl) {
        this.restTemplate = restTemplate;
        this.baseUrl = baseUrl;
    }

    @Override
    public List<Candidate> propose(SheetKind kind, String systemName,
                                   Map<String, String> sections, List<String> existingFieldNames) {
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("sheet", kind.wireName());
        req.put("system_name", systemName == null ? "" : systemName);
        req.put("sections", sections == null ? Map.of() : sections);
        req.put("existing_fields", existingFieldNames == null ? List.of() : existingFieldNames);
        return parse(call(req));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> call(Map<String, Object> req) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        Map<String, Object> resp;
        try {
            resp = restTemplate.postForObject(baseUrl + PATH, new HttpEntity<>(req, headers), Map.class);
        } catch (ResourceAccessException e) {
            throw new SheetProposalException("Le Brain est injoignable (timeout ou arrêté).", e);
        } catch (RestClientResponseException e) {
            throw new SheetProposalException(
                    "Le Brain a répondu HTTP " + e.getStatusCode().value() + " : " + e.getResponseBodyAsString(), e);
        } catch (Exception e) {
            throw new SheetProposalException("Erreur inattendue lors de l'appel au Brain.", e);
        }
        if (resp == null) throw new SheetProposalException("Le Brain a renvoyé une réponse vide.");
        return resp;
    }

    /** Lecture tolérante : une entrée mal formée est ignorée, le tri métier est fait en amont. */
    static List<Candidate> parse(Map<String, Object> resp) {
        List<Candidate> out = new ArrayList<>();
        if (!(resp.get("fields") instanceof List<?> fields)) return out;
        for (Object entry : fields) {
            if (!(entry instanceof Map<?, ?> field) || field.get("name") == null) continue;
            List<String> labels = new ArrayList<>();
            if (field.get("labels") instanceof List<?> rawLabels) {
                rawLabels.forEach(l -> { if (l != null) labels.add(l.toString()); });
            }
            out.add(new Candidate(
                    field.get("name").toString(),
                    field.get("type") == null ? null : field.get("type").toString(),
                    labels,
                    field.get("source") == null ? "" : field.get("source").toString()));
        }
        return out;
    }
}
