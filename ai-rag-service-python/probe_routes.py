import os

for k in ("MYSQL_ENABLED", "REDIS_ENABLED", "QDRANT_ENABLED", "SEARCH_ENABLED", "OBJECT_STORAGE_ENABLED"):
    os.environ[k] = "false"
os.environ["ALLOW_IN_MEMORY_INDEX_FALLBACK"] = "true"
os.environ["EMBEDDING_MODEL"] = "placeholder"
os.environ["LLM_MODEL"] = "placeholder"

from fastapi.testclient import TestClient
from app.main import app

paths = [
    "/internal/tasks/notify",
    "/ai-rag-service-python/internal/tasks/notify",
    "/api/ai-rag-service-python/internal/tasks/notify",
    "/api/ai-rag-service-python/ai-rag-service-python/internal/tasks/notify",
    "/service/internal/tasks/notify",
    "/health",
    "/ai-rag-service-python/health",
]

c = TestClient(app)
print("=== registered routes (partial) ===")
for r in app.routes:
    p = getattr(r, "path", "")
    if "notify" in p or "health" in p:
        print(" ", getattr(r, "methods", None), p)

print("=== probe POST /.../tasks/notify ===")
for p in paths:
    if "notify" not in p:
        continue
    resp = c.post(p, json={"trace_id": "", "task_code": "probe-nonexistent"})
    print(f"{p:70s} -> {resp.status_code} {resp.text[:60]}")
