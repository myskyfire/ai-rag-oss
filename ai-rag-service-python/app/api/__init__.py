from fastapi import APIRouter

router = APIRouter()


def setup_routes(app):
    """注册所有业务路由到 FastAPI 应用。"""
    from app.api import health  # noqa: F401

    app.include_router(router)

