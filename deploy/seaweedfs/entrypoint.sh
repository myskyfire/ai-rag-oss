#!/bin/sh
# SeaweedFS 单容器入口：从环境变量动态生成 S3 身份配置，避免把密钥写死在镜像/文件里。
set -eu

ACCESS_KEY="${S3_ACCESS_KEY:-${MINIO_ACCESS_KEY:-minioadmin}}"
SECRET_KEY="${S3_SECRET_KEY:-${MINIO_SECRET_KEY:-minioadmin}}"

cat > /tmp/airag-s3.json <<EOF
{
  "identities": [
    {
      "name": "airag",
      "credentials": [
        {"accessKey": "$ACCESS_KEY", "secretKey": "$SECRET_KEY"}
      ],
      "actions": ["Admin", "Read", "Write", "List", "Tagging"]
    }
  ]
}
EOF

echo "[airag] SeaweedFS S3 identity generated from env (provider=${S3_PROVIDER:-seaweedfs})"
exec weed "$@"
