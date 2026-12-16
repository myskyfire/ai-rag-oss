import asyncio
from pathlib import Path

import aiomysql


ROOT = Path(__file__).resolve().parents[2]
SQL_FILES = [
    ROOT / "rag-dev-assets" / "mysql" / "001_rag_schema.sql",
    ROOT / "rag-dev-assets" / "mysql" / "050_model_registry.sql",
    ROOT / "rag-dev-assets" / "mysql" / "100_seed_base_data.sql",
]


def split_sql_statements(content: str) -> list[str]:
    statements: list[str] = []
    current: list[str] = []
    in_single_quote = False
    in_double_quote = False

    for line in content.splitlines():
        stripped = line.strip()
        if not stripped or stripped.startswith("--"):
            continue
        current_line: list[str] = []
        for char in line:
            if char == "'" and not in_double_quote:
                in_single_quote = not in_single_quote
            elif char == '"' and not in_single_quote:
                in_double_quote = not in_double_quote
            if char == ";" and not in_single_quote and not in_double_quote:
                current_line.append(char)
                current.append("".join(current_line))
                statement = "\n".join(current).strip()
                if statement:
                    statements.append(statement[:-1].strip())
                current = []
                current_line = []
                continue
            current_line.append(char)
        if current_line:
            current.append("".join(current_line))

    trailing = "\n".join(current).strip()
    if trailing:
        statements.append(trailing)
    return statements


async def execute_file(connection: aiomysql.Connection, sql_file: Path) -> None:
    content = sql_file.read_text(encoding="utf-8")
    statements = split_sql_statements(content)
    async with connection.cursor() as cursor:
        for statement in statements:
            await cursor.execute(statement)


async def main() -> None:
    connection = await aiomysql.connect(
        host="127.0.0.1",
        port=3306,
        user="root",
        password="123456",
        autocommit=True,
        charset="utf8mb4",
    )
    try:
        for sql_file in SQL_FILES:
            await execute_file(connection, sql_file)
            print(f"applied: {sql_file.name}")
    finally:
        connection.close()
    print("hint: set MYSQL_ENABLED=true and REDIS_ENABLED=true for real runtime integration")


if __name__ == "__main__":
    asyncio.run(main())