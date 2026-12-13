from __future__ import annotations

import hmac
import json
import logging
import os
import sqlite3
from contextlib import asynccontextmanager
from dataclasses import dataclass
from pathlib import Path
from typing import AsyncIterator

import httpx
from dotenv import load_dotenv
from fastapi import Depends, FastAPI, HTTPException, Request
from fastapi.responses import Response, StreamingResponse
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer

load_dotenv()
logging.basicConfig(level=os.getenv("LOG_LEVEL", "INFO"))
logger = logging.getLogger("cade-gateway")
bearer = HTTPBearer(auto_error=False)

MAX_MEMORY_BYTES = 2 * 1024 * 1024
MAX_CONVERSATIONS = 60
MAX_MESSAGES = 80
MAX_TEXT_CHARS = 12000


@dataclass(frozen=True)
class Settings:
    strata_base_url: str = "http://127.0.0.1:8080/v1"
    strata_api_key: str = ""
    api_token: str = ""
    connect_timeout: float = 10.0
    read_timeout: float = 300.0
    memory_db_path: str = "data/cade-memory.sqlite3"

    @classmethod
    def from_env(cls) -> "Settings":
        return cls(
            strata_base_url=os.getenv("STRATA_BASE_URL", "http://127.0.0.1:8080/v1").rstrip("/"),
            strata_api_key=os.getenv("STRATA_API_KEY", ""),
            api_token=os.getenv("CADE_API_TOKEN", ""),
            connect_timeout=float(os.getenv("UPSTREAM_CONNECT_TIMEOUT", "10")),
            read_timeout=float(os.getenv("UPSTREAM_READ_TIMEOUT", "300")),
            memory_db_path=os.getenv("CADE_MEMORY_DB", "data/cade-memory.sqlite3"),
        )

    def validate(self) -> None:
        if len(self.api_token) < 32:
            raise RuntimeError("CADE_API_TOKEN is missing or shorter than 32 characters. Run setup.ps1.")
        if not self.strata_base_url.startswith(("http://127.0.0.1:", "http://localhost:", "https://")):
            raise RuntimeError("STRATA_BASE_URL must point to local Strata or an explicitly configured HTTPS endpoint.")


def create_app(settings: Settings | None = None, transport: httpx.AsyncBaseTransport | None = None) -> FastAPI:
    config = settings or Settings.from_env()
    timeout = httpx.Timeout(config.read_timeout, connect=config.connect_timeout)

    def connect_memory() -> sqlite3.Connection:
        path = Path(config.memory_db_path)
        if str(path) != ":memory:":
            path.parent.mkdir(parents=True, exist_ok=True)
        connection = sqlite3.connect(str(path), timeout=10)
        connection.execute("PRAGMA journal_mode=WAL")
        connection.execute("""
            CREATE TABLE IF NOT EXISTS conversations (
                id TEXT PRIMARY KEY,
                updated_at INTEGER NOT NULL,
                messages_json TEXT NOT NULL
            )
        """)
        return connection

    @asynccontextmanager
    async def lifespan(app: FastAPI):
        config.validate()
        app.state.memory_db = connect_memory()
        async with httpx.AsyncClient(timeout=timeout, transport=transport, trust_env=False) as client:
            app.state.upstream = client
            yield
        app.state.memory_db.close()

    app = FastAPI(
        title="Cade Gateway",
        version="0.2.0",
        description="Private authenticated bridge between Cade Android, local memory sync and a local Strata OpenAI-compatible API.",
        lifespan=lifespan,
    )

    async def require_token(
        credentials: HTTPAuthorizationCredentials | None = Depends(bearer),
    ) -> None:
        supplied = credentials.credentials if credentials and credentials.scheme.lower() == "bearer" else ""
        if not supplied or not hmac.compare_digest(supplied.encode("utf-8"), config.api_token.encode("utf-8")):
            raise HTTPException(status_code=401, detail="Invalid or missing gateway token", headers={"WWW-Authenticate": "Bearer"})

    def upstream_headers() -> dict[str, str]:
        headers = {"Accept": "application/json"}
        if config.strata_api_key:
            headers["Authorization"] = f"Bearer {config.strata_api_key}"
        return headers

    async def send_upstream(upstream_request: httpx.Request, stream: bool = False) -> httpx.Response:
        try:
            return await app.state.upstream.send(upstream_request, stream=stream)
        except httpx.ConnectError as exc:
            logger.warning("Cannot connect to Strata: %s", exc)
            raise HTTPException(status_code=502, detail="Cannot connect to Strata. Check that it is running on the PC.") from exc
        except httpx.TimeoutException as exc:
            raise HTTPException(status_code=504, detail="Strata request timed out") from exc

    @app.get("/health")
    async def health() -> dict[str, str]:
        return {"status": "ok", "service": "cade-gateway", "version": "0.2.0"}

    @app.get("/v1/models", dependencies=[Depends(require_token)])
    async def models() -> Response:
        upstream_request = app.state.upstream.build_request("GET", f"{config.strata_base_url}/models", headers=upstream_headers())
        upstream_response = await send_upstream(upstream_request)
        content = await upstream_response.aread()
        headers = {"Content-Type": upstream_response.headers.get("content-type", "application/json")}
        await upstream_response.aclose()
        return Response(content=content, status_code=upstream_response.status_code, headers=headers)

    @app.get("/v1/memory", dependencies=[Depends(require_token)])
    async def get_memory() -> dict:
        rows = app.state.memory_db.execute(
            "SELECT id, updated_at, messages_json FROM conversations ORDER BY updated_at ASC"
        ).fetchall()
        return {"conversations": [
            {"id": row[0], "updated_at": row[1], "messages": json.loads(row[2])}
            for row in rows
        ]}

    @app.put("/v1/memory", dependencies=[Depends(require_token)])
    async def put_memory(request: Request) -> dict:
        raw = await request.body()
        if len(raw) > MAX_MEMORY_BYTES:
            raise HTTPException(status_code=413, detail="Memory snapshot is larger than 2 MB")
        try:
            payload = json.loads(raw)
        except (json.JSONDecodeError, UnicodeDecodeError) as exc:
            raise HTTPException(status_code=400, detail="Request body must be valid JSON") from exc
        conversations = payload.get("conversations") if isinstance(payload, dict) else None
        if not isinstance(conversations, list) or len(conversations) > MAX_CONVERSATIONS:
            raise HTTPException(status_code=400, detail="Expected up to 60 conversations")
        now = __import__("time").time_ns() // 1_000_000
        prepared = []
        for conversation in conversations:
            if not isinstance(conversation, dict):
                raise HTTPException(status_code=400, detail="Invalid conversation record")
            conversation_id = conversation.get("id")
            messages = conversation.get("messages")
            updated_at = conversation.get("updated_at", now)
            if not isinstance(conversation_id, str) or not conversation_id or len(conversation_id) > 128:
                raise HTTPException(status_code=400, detail="Invalid conversation id")
            if not isinstance(messages, list) or len(messages) > MAX_MESSAGES:
                raise HTTPException(status_code=400, detail="Invalid conversation messages")
            if not isinstance(updated_at, int):
                updated_at = now
            safe_messages = []
            for message in messages:
                if not isinstance(message, dict) or message.get("role") not in ("user", "assistant"):
                    continue
                text = message.get("text")
                if isinstance(text, str) and text.strip():
                    safe_messages.append({"role": message["role"], "text": text[:MAX_TEXT_CHARS]})
            prepared.append((conversation_id, updated_at, json.dumps(safe_messages, ensure_ascii=False)))
        with app.state.memory_db:
            app.state.memory_db.executemany(
                """INSERT INTO conversations(id, updated_at, messages_json) VALUES(?, ?, ?)
                   ON CONFLICT(id) DO UPDATE SET
                   updated_at=MAX(conversations.updated_at, excluded.updated_at),
                   messages_json=CASE WHEN excluded.updated_at >= conversations.updated_at
                                      THEN excluded.messages_json ELSE conversations.messages_json END""",
                prepared,
            )
            app.state.memory_db.execute(
                """DELETE FROM conversations WHERE id NOT IN
                   (SELECT id FROM conversations ORDER BY updated_at DESC LIMIT ?)""",
                (MAX_CONVERSATIONS,),
            )
        count = app.state.memory_db.execute("SELECT COUNT(*) FROM conversations").fetchone()[0]
        return {"status": "ok", "received": len(prepared), "stored_conversations": count}

    @app.delete("/v1/memory", dependencies=[Depends(require_token)])
    async def clear_memory() -> dict[str, str]:
        with app.state.memory_db:
            app.state.memory_db.execute("DELETE FROM conversations")
        # Reclaim free pages and truncate the WAL so a full wipe also shrinks
        # the local database file on the PC.
        app.state.memory_db.execute("PRAGMA wal_checkpoint(TRUNCATE)")
        app.state.memory_db.execute("VACUUM")
        return {"status": "ok"}

    @app.post("/v1/chat/completions", dependencies=[Depends(require_token)])
    async def chat_completions(request: Request) -> Response:
        try:
            payload = await request.json()
        except (json.JSONDecodeError, UnicodeDecodeError) as exc:
            raise HTTPException(status_code=400, detail="Request body must be valid JSON") from exc
        if not isinstance(payload, dict) or not isinstance(payload.get("messages"), list):
            raise HTTPException(status_code=400, detail="Expected an OpenAI-compatible JSON body with a messages array")

        wants_stream = payload.get("stream") is True
        body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        headers = {**upstream_headers(), "Content-Type": "application/json"}
        upstream_request = app.state.upstream.build_request(
            "POST", f"{config.strata_base_url}/chat/completions", headers=headers, content=body
        )
        upstream_response = await send_upstream(upstream_request, stream=wants_stream)

        if not wants_stream or upstream_response.status_code >= 400:
            content = await upstream_response.aread()
            response_headers = {
                name: upstream_response.headers[name]
                for name in ("content-type", "cache-control")
                if name in upstream_response.headers
            }
            await upstream_response.aclose()
            return Response(content=content, status_code=upstream_response.status_code, headers=response_headers)

        async def event_stream() -> AsyncIterator[bytes]:
            try:
                if upstream_response.is_stream_consumed:
                    if upstream_response.content:
                        yield upstream_response.content
                else:
                    async for chunk in upstream_response.aiter_raw():
                        yield chunk
            except httpx.HTTPError:
                logger.exception("Strata stream interrupted")
                yield b'data: {"error":{"message":"Upstream stream interrupted"}}\n\n'
            finally:
                await upstream_response.aclose()

        stream_headers = {
            "Content-Type": upstream_response.headers.get("content-type", "text/event-stream"),
            "Cache-Control": "no-cache, no-transform",
            "X-Accel-Buffering": "no",
        }
        return StreamingResponse(event_stream(), status_code=upstream_response.status_code, headers=stream_headers)

    return app


app = create_app()
