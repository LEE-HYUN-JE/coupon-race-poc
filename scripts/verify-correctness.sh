#!/bin/bash
# 부하 테스트 후 초과 발급 여부를 확인

set -e

ADMIN_URL="${ADMIN_URL:-http://localhost:8081}"
COUPON_ID="${COUPON_ID:-1}"

echo "========== 정합성 검증 =========="

echo "▶ [API] 발급 현황:"
STATUS=$(curl -s "${ADMIN_URL}/admin/coupons/${COUPON_ID}/status")
echo "${STATUS}" | python3 -m json.tool

REDIS_COUNT=$(echo "${STATUS}" | python3 -c "import sys,json; d=json.load(sys.stdin); print(d['redisCounter'])")
RDB_COUNT=$(echo "${STATUS}"   | python3 -c "import sys,json; d=json.load(sys.stdin); print(d['rdbIssuanceCount'])")
TOTAL=$(echo "${STATUS}"       | python3 -c "import sys,json; d=json.load(sys.stdin); print(d['totalCount'])")
OVER=$(echo "${STATUS}"        | python3 -c "import sys,json; d=json.load(sys.stdin); print(d['overIssued'])")

echo ""
echo "▶ [결과 요약]"
echo "  발급 가능:         ${TOTAL} 건"
echo "  Redis 카운터:      ${REDIS_COUNT} 건"
echo "  MySQL 이력:        ${RDB_COUNT} 건"

if [ "${OVER}" = "True" ]; then
    echo "  판정: ❌ 초과 발급 발생 — Redis 카운터 ${REDIS_COUNT} > totalCount ${TOTAL}"
elif [ "${REDIS_COUNT}" -eq "${TOTAL}" ]; then
    echo "  판정: ✅ 정확히 ${TOTAL}건 발급 — 정합성 보장"
else
    echo "  판정: ⚠️  ${REDIS_COUNT}건 발급 (테스트 부하 부족 또는 진행 중)"
fi

if [ "${RDB_COUNT}" -lt "${REDIS_COUNT}" ]; then
    PENDING=$((REDIS_COUNT - RDB_COUNT))
    echo "  참고: MySQL 미반영 ${PENDING}건 — Kafka consumer 처리 대기 중"
fi

echo "=================================="
