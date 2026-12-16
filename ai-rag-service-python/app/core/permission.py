"""
权限检查与过滤模块。

设计依据：RAG权限模型详细设计文档.md § 11 检索链路中的权限过滤设计
"""

from typing import List, Optional, Dict, Any
from enum import Enum
import logging

LOGGER = logging.getLogger(__name__)


class VisibilityScope(str, Enum):
    """可见范围枚举."""
    PUBLIC = "public"
    TEAM = "team"
    PROJECT = "project"
    PRIVATE = "private"
    CUSTOM = "custom"


class PermissionType(str, Enum):
    """权限类型枚举."""
    READ = "read"
    EDIT = "edit"
    MANAGE = "manage"


class EffectType(str, Enum):
    """效果类型枚举."""
    ALLOW = "allow"
    DENY = "deny"


class SubjectType(str, Enum):
    """主体类型枚举."""
    USER = "user"
    TEAM = "team"
    ROLE = "role"
    GROUP = "group"


class SearchPermissionContext:
    """
    检索权限上下文。

    用于在检索链路中传递权限信息，避免重复查询和计算。
    """

    def __init__(
        self,
        user_id: Optional[int] = None,
        team_id: Optional[int] = None,
        is_admin: bool = False,
        accessible_visibility_scopes: Optional[List[str]] = None,
    ):
        self.user_id = user_id
        self.team_id = team_id
        self.is_admin = is_admin
        self.accessible_visibility_scopes = accessible_visibility_scopes or []

    def can_access_by_scope(self, visibility_scope: str, resource_team_id: Optional[int] = None) -> bool:
        """
        基于visibility_scope判定是否可访问。

        Args:
            visibility_scope: 资源的可见范围
            resource_team_id: 资源所属团队ID

        Returns:
            是否可访问
        """
        if self.is_admin:
            return True

        # 尊重显式授权的可见范围集合：不在授权范围内的 scope 一律拒绝
        if visibility_scope not in self.accessible_visibility_scopes:
            return False

        if visibility_scope == VisibilityScope.PUBLIC:
            return True

        if visibility_scope == VisibilityScope.TEAM:
            return self.team_id is not None and self.team_id == resource_team_id

        if visibility_scope in (VisibilityScope.PROJECT, VisibilityScope.CUSTOM):
            # 一期暂通过team_id处理
            return self.team_id is not None and self.team_id == resource_team_id

        if visibility_scope == VisibilityScope.PRIVATE:
            # 私有资源一期由后端Java侧判定
            return False

        return False


class ChunkPermissionValidator:
    """
    Chunk（分片）权限验证器。

    在问答链路中对每个检索返回的分片进行二次权限校验。
    """

    @staticmethod
    def validate_chunk_access(
        chunk: Dict[str, Any],
        context: SearchPermissionContext,
    ) -> bool:
        """
        检验单个chunk是否对当前用户可见。

        Args:
            chunk: 分片元数据，应包含 visibility_scope, kb_id, team_id 等
            context: 权限上下文

        Returns:
            是否可访问
        """
        if context.is_admin:
            return True

        visibility_scope = chunk.get("visibility_scope", VisibilityScope.PUBLIC)
        resource_team_id = chunk.get("team_id")

        return context.can_access_by_scope(visibility_scope, resource_team_id)

    @staticmethod
    def filter_chunks(
        chunks: List[Dict[str, Any]],
        context: SearchPermissionContext,
    ) -> List[Dict[str, Any]]:
        """
        过滤分片列表，移除用户无权访问的分片。

        Args:
            chunks: 分片列表
            context: 权限上下文

        Returns:
            过滤后的分片列表
        """
        filtered = []
        for chunk in chunks:
            if ChunkPermissionValidator.validate_chunk_access(chunk, context):
                filtered.append(chunk)
            else:
                LOGGER.debug("【权限】分片被过滤 | chunk_id=%s | user_id=%s", chunk.get('id'), context.user_id)

        return filtered


def build_search_permission_context(
    user_id: Optional[int] = None,
    team_id: Optional[int] = None,
    is_admin: bool = False,
) -> SearchPermissionContext:
    """
    构建检索权限上下文。

    Args:
        user_id: 用户ID
        team_id: 团队ID
        is_admin: 是否管理员

    Returns:
        权限上下文对象
    """
    accessible_scopes = ["public"]

    if is_admin:
        accessible_scopes.extend(["public", "team", "project", "private", "custom"])
    elif team_id is not None:
        accessible_scopes.extend(["team", "project"])

    return SearchPermissionContext(
        user_id=user_id,
        team_id=team_id,
        is_admin=is_admin,
        accessible_visibility_scopes=accessible_scopes,
    )
