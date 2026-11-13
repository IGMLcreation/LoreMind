"""Journal du Brain : une erreur 5xx renvoyée par une route y figure avec son détail.

En application de bureau, la sortie du Brain est écrite dans `logs/brain.log`. Sans ce
détail, le journal ne garderait que « 502 Bad Gateway » et la cause (clé refusée, quota,
modèle inconnu…) resterait introuvable.
"""
from __future__ import annotations

import logging

import pytest
from fastapi import HTTPException
from fastapi.testclient import TestClient

from app.api.deps import get_llm_provider
from app.main import app

_SECRET = "secret-de-test"
_BODY = {"method_name": "Donjon en 5 salles", "idea": "Une tour", "fields": [{"key": "name", "label": "Nom"}]}


@pytest.fixture
def client(monkeypatch):
    monkeypatch.setenv("INTERNAL_SHARED_SECRET", _SECRET)
    with TestClient(app) as test_client:
        test_client.headers["X-Internal-Secret"] = _SECRET
        yield test_client
    app.dependency_overrides.clear()


def test_a_5xx_error_is_logged_with_its_detail_and_still_returned(client, caplog):
    def failing_provider():
        raise HTTPException(status_code=502, detail="Erreur Mistral : clé refusée (401).")

    app.dependency_overrides[get_llm_provider] = failing_provider
    with caplog.at_level(logging.WARNING, logger="app.main"):
        response = client.post("/generate/guided-answers", json=_BODY)

    assert response.status_code == 502
    assert response.json() == {"detail": "Erreur Mistral : clé refusée (401)."}
    logged = [r.getMessage() for r in caplog.records if r.name == "app.main"]
    assert logged == ["POST /generate/guided-answers -> HTTP 502 : Erreur Mistral : clé refusée (401)."]


def test_a_4xx_error_is_not_logged(client, caplog):
    def refusing_provider():
        raise HTTPException(status_code=422, detail="Demande invalide.")

    app.dependency_overrides[get_llm_provider] = refusing_provider
    with caplog.at_level(logging.WARNING, logger="app.main"):
        response = client.post("/generate/guided-answers", json=_BODY)

    assert response.status_code == 422
    assert [r for r in caplog.records if r.name == "app.main"] == []
