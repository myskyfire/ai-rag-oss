"""大文件流式下载与按路径解析测试（一两百兆 PDF 场景）。"""
from __future__ import annotations

from unittest.mock import MagicMock

import pytest

from app.infra.storage import ObjectStorageClient
from app.worker.ingest.parser_registry import PdfParser
from app.worker.ingest.parser_service import ParserService


class _FakeResponse:
    def __init__(self, chunks: list[bytes]) -> None:
        self._chunks = list(chunks)
        self.read_sizes: list[int] = []
        self.closed = False
        self.released = False

    def read(self, amt: int = -1) -> bytes:
        self.read_sizes.append(amt)
        return self._chunks.pop(0) if self._chunks else b""

    def close(self) -> None:
        self.closed = True

    def release_conn(self) -> None:
        self.released = True


@pytest.mark.anyio
async def test_load_file_downloads_in_chunks_to_temp_file(monkeypatch) -> None:
    client = ObjectStorageClient(
        endpoint="http://127.0.0.1:9000", bucket="ai-rag",
        access_key="k", secret_key="s", enabled=True,
    )
    payload = [b"%PDF-1.7\n", b"a" * (1024 * 1024), b"tail"]
    response = _FakeResponse(payload)
    fake_minio = MagicMock()
    fake_minio.get_object.return_value = response
    async def _fake_ensure_client():
        return fake_minio

    monkeypatch.setattr(client, "_memory_mode", False)
    monkeypatch.setattr(client, "_ensure_client", _fake_ensure_client)

    path = await client.load_file("raw/1/hash_big.pdf", suffix=".pdf")

    try:
        assert path.suffix == ".pdf"
        assert path.exists()
        data = path.read_bytes()
        assert data == b"".join(payload)
        assert response.closed and response.released
        assert len(response.read_sizes) == 4
        assert set(response.read_sizes) == {1024 * 1024}
        fake_minio.get_object.assert_called_once_with("ai-rag", "raw/1/hash_big.pdf")
    finally:
        path.unlink(missing_ok=True)


@pytest.mark.anyio
async def test_pdf_parse_source_path_matches_bytes(tmp_path) -> None:
    import fitz

    doc = fitz.open()
    page = doc.new_page()
    page.insert_text((72, 72), "Hello large PDF streaming")
    raw = doc.tobytes()
    doc.close()

    pdf_path = tmp_path / "large.pdf"
    pdf_path.write_bytes(raw)

    parser = PdfParser()
    from_path = await parser.parse_source(pdf_path, filename="large.pdf")
    from_bytes = await parser.parse_bytes(raw, filename="large.pdf")

    assert "Hello large PDF streaming" in from_path["raw_text"]
    assert from_path["raw_text"] == from_bytes["raw_text"]
    assert from_path["sections"] == from_bytes["sections"]


@pytest.mark.anyio
async def test_parser_service_routes_path_to_parse_source(tmp_path, monkeypatch) -> None:
    pdf_path = tmp_path / "large.pdf"
    pdf_path.write_bytes(b"%PDF-1.7\n")
    captured = {}

    class FakePdfParser:
        async def parse_source(self, source, filename: str = "") -> dict:
            captured["source"] = source
            captured["filename"] = filename
            return {"title": "ok", "raw_text": "ok", "sections": []}

    service = ParserService()
    monkeypatch.setattr(service._registry, "get_parser", lambda mode: FakePdfParser())

    result = await service.parse_source(pdf_path, parse_mode="pdf", filename="large.pdf")

    assert result["raw_text"] == "ok"
    assert captured["source"] == pdf_path
    assert captured["filename"] == "large.pdf"
