import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import httpx
from fastapi.testclient import TestClient
from app import Settings, create_app

TOKEN = "test-token-with-more-than-thirty-two-characters"

def make_client():
    def upstream(request: httpx.Request) -> httpx.Response:
        if request.url.path.endswith("/models"):
            return httpx.Response(200, json={"data": [{"id": "test-model"}]})
        payload = json.loads(request.content)
        if payload.get("stream"):
            return httpx.Response(200, headers={"content-type": "text/event-stream"}, content=b'data: {"choices":[{"delta":{"content":"hello"}}]}\n\ndata: [DONE]\n\n')
        return httpx.Response(200, json={"choices": [{"message": {"content": "hello"}}]})
    settings = Settings(strata_base_url="http://127.0.0.1:8080/v1", api_token=TOKEN, memory_db_path=":memory:")
    return TestClient(create_app(settings, transport=httpx.MockTransport(upstream)))

def test_health_is_available():
    with make_client() as client:
        response = client.get("/health")
        assert response.status_code == 200 and response.json()["status"] == "ok"

def test_api_requires_bearer_token():
    with make_client() as client:
        assert client.get("/v1/models").status_code == 401
        assert client.get("/v1/models", headers={"Authorization": "Bearer wrong"}).status_code == 401

def test_models_are_proxied():
    with make_client() as client:
        response = client.get("/v1/models", headers={"Authorization": f"Bearer {TOKEN}"})
        assert response.status_code == 200 and response.json()["data"][0]["id"] == "test-model"

def test_non_streaming_chat_is_proxied():
    with make_client() as client:
        response = client.post("/v1/chat/completions", headers={"Authorization": f"Bearer {TOKEN}"}, json={"model": "test-model", "messages": [{"role": "user", "content": "hi"}], "stream": False})
        assert response.status_code == 200 and response.json()["choices"][0]["message"]["content"] == "hello"

def test_streaming_chat_preserves_sse():
    with make_client() as client:
        response = client.post("/v1/chat/completions", headers={"Authorization": f"Bearer {TOKEN}"}, json={"model": "test-model", "messages": [{"role": "user", "content": "hi"}], "stream": True})
        assert response.status_code == 200
        assert response.headers["content-type"].startswith("text/event-stream")
        assert "data: [DONE]" in response.text

def test_invalid_payload_is_rejected():
    with make_client() as client:
        response = client.post("/v1/chat/completions", headers={"Authorization": f"Bearer {TOKEN}"}, json={"model": "test-model"})
        assert response.status_code == 400

def test_memory_sync_requires_token():
    with make_client() as client:
        assert client.get("/v1/memory").status_code == 401
        assert client.put("/v1/memory", json={"conversations": []}).status_code == 401
        assert client.delete("/v1/memory").status_code == 401

def test_memory_round_trip_and_upsert():
    with make_client() as client:
        headers = {"Authorization": f"Bearer {TOKEN}"}
        snapshot = {"conversations": [{
            "id": "chat-1", "updated_at": 1000,
            "messages": [
                {"role": "user", "text": "Remember this"},
                {"role": "assistant", "text": "I will"},
                {"role": "system", "text": "must not persist"},
            ],
        }]}
        saved = client.put("/v1/memory", headers=headers, json=snapshot)
        assert saved.status_code == 200
        assert saved.json()["stored_conversations"] == 1
        loaded = client.get("/v1/memory", headers=headers).json()["conversations"]
        assert loaded[0]["id"] == "chat-1"
        assert loaded[0]["messages"] == [
            {"role": "user", "text": "Remember this"},
            {"role": "assistant", "text": "I will"},
        ]
        client.put("/v1/memory", headers=headers, json={"conversations": [{
            "id": "chat-1", "updated_at": 2000,
            "messages": [{"role": "assistant", "text": "Updated"}],
        }]})
        loaded = client.get("/v1/memory", headers=headers).json()["conversations"]
        assert len(loaded) == 1 and loaded[0]["messages"][0]["text"] == "Updated"

def test_memory_validation_and_clear():
    with make_client() as client:
        headers = {"Authorization": f"Bearer {TOKEN}"}
        assert client.put("/v1/memory", headers=headers, json={"conversations": "no"}).status_code == 400
        client.put("/v1/memory", headers=headers, json={"conversations": [{
            "id": "chat-1", "messages": [{"role": "user", "text": "hello"}],
        }]})
        assert client.delete("/v1/memory", headers=headers).status_code == 200
        assert client.get("/v1/memory", headers=headers).json()["conversations"] == []
