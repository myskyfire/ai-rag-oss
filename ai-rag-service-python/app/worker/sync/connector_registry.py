"""连接器注册表（执行面）——仿 ParserRegistry 的发现机制。

内置连接器构造时注册；外部连接器放 extensions/connectors/ 目录（可用
RAG_CONNECTOR_EXTENSIONS_DIR 覆盖），扫描其中的 BaseConnector 子类自动注册。
单个扩展文件异常隔离，不影响主流程；目录不存在静默跳过。
"""

from __future__ import annotations

import importlib.util
import inspect
import logging
import os
import sys
from pathlib import Path
from types import ModuleType
from typing import Any

from app.worker.sync.base_connector import BaseConnector

logger = logging.getLogger(__name__)

DEFAULT_EXTENSIONS_DIR = "extensions/connectors"


class UnknownConnectorError(RuntimeError):
    """请求未注册的连接器类型。禁止静默跳过——配了源却不同步是最隐蔽的故障。"""


class ConnectorRegistry:
    def __init__(
        self,
        builtins: list[BaseConnector] | None = None,
        extensions_dir: str | None = None,
    ) -> None:
        self._connectors: dict[str, BaseConnector] = {}
        self._sources: dict[str, str] = {}
        for connector in builtins or []:
            self._register(connector, "builtin")

        directory = Path(
            extensions_dir
            or os.getenv("RAG_CONNECTOR_EXTENSIONS_DIR", DEFAULT_EXTENSIONS_DIR)
        )
        self._discover_directory(directory)

    @staticmethod
    def _normalize(source_type: str) -> str:
        return (source_type or "").strip().lower()

    def _register(self, connector: BaseConnector, source: str) -> None:
        if connector is None:
            return
        key = self._normalize(connector.SOURCE_TYPE)
        if not key:
            logger.warning("【连接器】忽略无 SOURCE_TYPE 的实现 | impl=%s", type(connector).__name__)
            return
        if key in self._connectors:
            logger.warning(
                "【连接器】type 冲突，保留已有实现 | type=%s | kept=%s | ignored=%s",
                key, type(self._connectors[key]).__name__, type(connector).__name__,
            )
            return
        self._connectors[key] = connector
        self._sources[key] = source

    def _discover_directory(self, directory: Path) -> None:
        if not directory.is_dir():
            return
        for path in sorted(directory.glob("*.py")):
            if path.name.startswith("_"):
                continue
            try:
                module = self._load_module(path)
                for _, obj in inspect.getmembers(module, inspect.isclass):
                    if (
                        issubclass(obj, BaseConnector)
                        and obj is not BaseConnector
                        and obj.SOURCE_TYPE
                    ):
                        self._register(obj(), "extension")
            except Exception:  # noqa: BLE001 - 单个扩展文件异常隔离，不影响主流程
                logger.exception("【连接器】加载扩展文件失败，已跳过 | path=%s", path)

    @staticmethod
    def _load_module(path: Path) -> ModuleType:
        module_name = f"rag_connector_ext_{path.stem}"
        spec = importlib.util.spec_from_file_location(module_name, path)
        if spec is None or spec.loader is None:
            raise ImportError(f"cannot load connector extension: {path}")
        module = importlib.util.module_from_spec(spec)
        sys.modules[module_name] = module
        spec.loader.exec_module(module)
        return module

    def register(self, connector: BaseConnector) -> None:
        """运行时显式注册（后注册者不覆盖同名，保持内置优先的一致性）。"""
        self._register(connector, "runtime")

    def get(self, source_type: str) -> BaseConnector:
        connector = self._connectors.get(self._normalize(source_type))
        if connector is None:
            raise UnknownConnectorError(
                f"未注册的数据源连接器 type={source_type!r}；已注册：{sorted(self._connectors)}"
            )
        return connector

    def find(self, source_type: str) -> BaseConnector | None:
        """不抛异常地查询，供探测场景使用。"""
        return self._connectors.get(self._normalize(source_type))

    def contains(self, source_type: str) -> bool:
        return self._normalize(source_type) in self._connectors

    def types(self) -> list[str]:
        return sorted(self._connectors)

    def describe(self) -> dict[str, str]:
        """诊断快照：type → 类名 + 来源。"""
        return {
            key: f"{type(self._connectors[key]).__name__} ({self._sources[key]})"
            for key in self._connectors
        }


def default_registry() -> ConnectorRegistry:
    """构造默认注册表：内置连接器 + 目录扩展。

    延迟 import 内置连接器，避免模块循环依赖；新增内置源只需在此加一行。
    """
    from app.worker.sync.adapters import (
        ConfluenceConnectorAdapter,
        FeishuConnectorAdapter,
        WebUrlConnectorAdapter,
    )

    return ConnectorRegistry(
        builtins=[
            FeishuConnectorAdapter(),
            ConfluenceConnectorAdapter(),
            WebUrlConnectorAdapter(),
        ]
    )
