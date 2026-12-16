import os
from dotenv import load_dotenv

# 模拟 main.py 的加载过程
_env = os.getenv("env", "dev").lower()
load_dotenv(".env", override=True, interpolate=False)
load_dotenv(f".env.{_env}", override=True, interpolate=False)

print(f"EMBEDDING_MODEL={os.getenv('EMBEDDING_MODEL')}")
print(f"RERANK_MODEL={os.getenv('RERANK_MODEL')}")
print(f"EMBEDDING_API_URL={os.getenv('EMBEDDING_API_URL')}")
print(f"RERANK_API_URL={os.getenv('RERANK_API_URL')}")
