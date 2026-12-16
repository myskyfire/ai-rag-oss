"""
权限模块单元测试。

@author Copilot
@since 2026-07-02
"""
import unittest
from typing import Dict, List

from app.core.permission import (
    VisibilityScope,
    PermissionType,
    EffectType,
    SubjectType,
    SearchPermissionContext,
    ChunkPermissionValidator,
    build_search_permission_context,
)


class TestVisibilityScope(unittest.TestCase):
    """可见范围枚举测试"""

    def test_visibility_scope_values(self):
        """测试所有可见范围枚举值"""
        self.assertEqual(VisibilityScope.PUBLIC.value, "public")
        self.assertEqual(VisibilityScope.TEAM.value, "team")
        self.assertEqual(VisibilityScope.PROJECT.value, "project")
        self.assertEqual(VisibilityScope.PRIVATE.value, "private")
        self.assertEqual(VisibilityScope.CUSTOM.value, "custom")


class TestSearchPermissionContext(unittest.TestCase):
    """权限上下文类测试"""

    def test_context_creation(self):
        """测试权限上下文创建"""
        context = SearchPermissionContext(
            user_id=1,
            team_id=100,
            is_admin=False,
            accessible_visibility_scopes=["public", "team"],
        )

        self.assertEqual(context.user_id, 1)
        self.assertEqual(context.team_id, 100)
        self.assertFalse(context.is_admin)
        self.assertEqual(context.accessible_visibility_scopes, ["public", "team"])

    def test_admin_context_has_all_scopes(self):
        """测试管理员上下文包含所有可见范围"""
        context = SearchPermissionContext(
            user_id=1,
            team_id=100,
            is_admin=True,
            accessible_visibility_scopes=["public", "team", "project", "private", "custom"],
        )

        self.assertTrue(context.is_admin)
        self.assertIn("private", context.accessible_visibility_scopes)

    def test_public_scope_access(self):
        """测试PUBLIC范围可见性判定"""
        context = SearchPermissionContext(
            user_id=1, team_id=100, is_admin=False, accessible_visibility_scopes=["public"]
        )

        result = context.can_access_by_scope(
            VisibilityScope.PUBLIC.value, resource_team_id=200
        )
        self.assertTrue(result, "PUBLIC范围应该允许访问")

    def test_team_scope_access_same_team(self):
        """测试TEAM范围同一团队可访问"""
        context = SearchPermissionContext(
            user_id=1, team_id=100, is_admin=False, accessible_visibility_scopes=["team"]
        )

        result = context.can_access_by_scope(
            VisibilityScope.TEAM.value, resource_team_id=100
        )
        self.assertTrue(result, "同一团队的TEAM范围资源应该允许访问")

    def test_team_scope_access_different_team(self):
        """测试TEAM范围不同团队拒绝访问"""
        context = SearchPermissionContext(
            user_id=1, team_id=100, is_admin=False, accessible_visibility_scopes=["team"]
        )

        result = context.can_access_by_scope(
            VisibilityScope.TEAM.value, resource_team_id=200
        )
        self.assertFalse(result, "不同团队的TEAM范围资源应该拒绝访问")

    def test_project_scope_access(self):
        """测试PROJECT范围访问"""
        context = SearchPermissionContext(
            user_id=1,
            team_id=100,
            is_admin=False,
            accessible_visibility_scopes=["project"],
        )

        result = context.can_access_by_scope(
            VisibilityScope.PROJECT.value, resource_team_id=100
        )
        self.assertTrue(result, "PROJECT范围同一团队应该允许访问")

    def test_private_scope_only_admin(self):
        """测试PRIVATE范围只有管理员可访问"""
        context = SearchPermissionContext(
            user_id=1, team_id=100, is_admin=True, accessible_visibility_scopes=["private"]
        )

        result = context.can_access_by_scope(VisibilityScope.PRIVATE.value, resource_team_id=200)
        self.assertTrue(result, "管理员应该可以访问PRIVATE范围")


class TestChunkPermissionValidator(unittest.TestCase):
    """分片权限校验器测试"""

    def setUp(self):
        """初始化测试数据"""
        self.validator = ChunkPermissionValidator()

    def test_filter_public_chunks(self):
        """测试过滤PUBLIC范围的分片"""
        context = SearchPermissionContext(
            user_id=1,
            team_id=100,
            is_admin=False,
            accessible_visibility_scopes=["public", "team"],
        )

        chunks = [
            {
                "id": 1,
                "content": "Public chunk 1",
                "visibility_scope": "public",
                "team_id": 100,
            },
            {
                "id": 2,
                "content": "Public chunk 2",
                "visibility_scope": "public",
                "team_id": 100,
            },
        ]

        result = self.validator.filter_chunks(chunks, context)
        self.assertEqual(len(result), 2, "PUBLIC范围的分片应该全部通过")

    def test_filter_team_chunks_same_team(self):
        """测试过滤同一团队TEAM范围的分片"""
        context = SearchPermissionContext(
            user_id=1,
            team_id=100,
            is_admin=False,
            accessible_visibility_scopes=["public", "team"],
        )

        chunks = [
            {"id": 1, "content": "Team chunk", "visibility_scope": "team", "team_id": 100},
            {"id": 2, "content": "Other chunk", "visibility_scope": "team", "team_id": 200},
        ]

        result = self.validator.filter_chunks(chunks, context)
        self.assertEqual(len(result), 1, "只有同一团队的TEAM分片应该通过")
        self.assertEqual(result[0]["id"], 1)

    def test_filter_private_chunks_non_admin(self):
        """测试非管理员过滤PRIVATE范围分片"""
        context = SearchPermissionContext(
            user_id=1,
            team_id=100,
            is_admin=False,
            accessible_visibility_scopes=["public"],
        )

        chunks = [
            {"id": 1, "content": "Public", "visibility_scope": "public", "team_id": 100},
            {"id": 2, "content": "Private", "visibility_scope": "private", "team_id": 100},
        ]

        result = self.validator.filter_chunks(chunks, context)
        self.assertEqual(len(result), 1, "非管理员应该无法访问PRIVATE分片")
        self.assertEqual(result[0]["id"], 1)

    def test_filter_private_chunks_admin(self):
        """测试管理员可以过滤PRIVATE范围分片"""
        context = SearchPermissionContext(
            user_id=1,
            team_id=100,
            is_admin=True,
            accessible_visibility_scopes=["public", "private"],
        )

        chunks = [
            {"id": 1, "content": "Public", "visibility_scope": "public", "team_id": 100},
            {"id": 2, "content": "Private", "visibility_scope": "private", "team_id": 100},
        ]

        result = self.validator.filter_chunks(chunks, context)
        self.assertEqual(len(result), 2, "管理员应该可以访问所有分片")

    def test_validate_chunk_access_public(self):
        """测试单个分片PUBLIC范围访问"""
        context = SearchPermissionContext(
            user_id=1, team_id=100, is_admin=False, accessible_visibility_scopes=["public"]
        )

        chunk = {"id": 1, "content": "Public chunk", "visibility_scope": "public", "team_id": 200}

        result = self.validator.validate_chunk_access(chunk, context)
        self.assertTrue(result, "PUBLIC范围分片应该通过验证")

    def test_validate_chunk_access_team(self):
        """测试单个分片TEAM范围访问"""
        context = SearchPermissionContext(
            user_id=1, team_id=100, is_admin=False, accessible_visibility_scopes=["team"]
        )

        chunk = {"id": 1, "content": "Team chunk", "visibility_scope": "team", "team_id": 100}

        result = self.validator.validate_chunk_access(chunk, context)
        self.assertTrue(result, "同一团队TEAM范围分片应该通过验证")

    def test_validate_chunk_access_denied(self):
        """测试单个分片访问被拒绝"""
        context = SearchPermissionContext(
            user_id=1, team_id=100, is_admin=False, accessible_visibility_scopes=["public"]
        )

        chunk = {"id": 1, "content": "Team chunk", "visibility_scope": "team", "team_id": 200}

        result = self.validator.validate_chunk_access(chunk, context)
        self.assertFalse(result, "不同团队TEAM范围分片应该被拒绝")

    def test_mixed_visibility_chunks(self):
        """测试混合可见范围的分片过滤"""
        context = SearchPermissionContext(
            user_id=1,
            team_id=100,
            is_admin=False,
            accessible_visibility_scopes=["public", "team"],
        )

        chunks = [
            {"id": 1, "content": "Public", "visibility_scope": "public", "team_id": 200},
            {"id": 2, "content": "Team 100", "visibility_scope": "team", "team_id": 100},
            {"id": 3, "content": "Team 200", "visibility_scope": "team", "team_id": 200},
            {"id": 4, "content": "Project", "visibility_scope": "project", "team_id": 100},
            {"id": 5, "content": "Private", "visibility_scope": "private", "team_id": 100},
        ]

        result = self.validator.filter_chunks(chunks, context)
        # 应该通过: 1(public), 2(team且same_team)
        # 应该拒绝: 3(team但不同team), 4(project但无权), 5(private但非admin)
        self.assertEqual(len(result), 2, "应该只有2个分片通过")
        self.assertEqual([c["id"] for c in result], [1, 2])


class TestBuildSearchPermissionContext(unittest.TestCase):
    """权限上下文工厂函数测试"""

    def test_build_admin_context(self):
        """测试构建管理员权限上下文"""
        context = build_search_permission_context(user_id=1, team_id=100, is_admin=True)

        self.assertTrue(context.is_admin)
        self.assertIn("private", context.accessible_visibility_scopes)
        self.assertIn("custom", context.accessible_visibility_scopes)

    def test_build_normal_user_context(self):
        """测试构建普通用户权限上下文"""
        context = build_search_permission_context(user_id=1, team_id=100, is_admin=False)

        self.assertFalse(context.is_admin)
        self.assertIn("public", context.accessible_visibility_scopes)
        self.assertIn("team", context.accessible_visibility_scopes)
        self.assertNotIn("private", context.accessible_visibility_scopes)


if __name__ == "__main__":
    unittest.main()
