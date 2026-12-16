#!/bin/sh
# =============================================================================
# start.sh — 服务启动脚本（开发者自行维护）
#
# 规范要求：
#   - 服务必须监听 0.0.0.0:80（端口硬编码，不可修改）
#   - 日志输出到 stdout，不写文件
#
# 框架示例（根据项目情况选择其中一种）：
#
#   FastAPI（单进程，开发/低负载）：
#     exec uvicorn app.main:app --host 0.0.0.0 --port 80
#
#   FastAPI（多进程，生产推荐）：
#     exec gunicorn app.main:app \
#       --worker-class uvicorn.workers.UvicornWorker \
#       --bind 0.0.0.0:80 \
#       --workers ${APP_WORKERS:-2}
#
#   Flask：
#     exec gunicorn app.main:app \
#       --bind 0.0.0.0:80 \
#       --workers ${APP_WORKERS:-2}
#
#   Django：
#     exec gunicorn myproject.wsgi:application \
#       --bind 0.0.0.0:80 \
#       --workers ${APP_WORKERS:-2}
# =============================================================================

exec uvicorn app.main:app \
  --host 0.0.0.0 \
  --port 80 \
  --log-level "${LOG_LEVEL:-info}"

