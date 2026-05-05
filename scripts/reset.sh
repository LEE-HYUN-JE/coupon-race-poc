#!/bin/bash
# 쿠폰 카운터 초기화 (테스트 라운드 사이에 실행)

set -e

ADMIN_URL="${ADMIN_URL:-http://localhost:8081}"
COUPON_ID="${COUPON_ID:-1}"

echo "▶ 쿠폰 초기화 중... (couponId=${COUPON_ID})"
curl -s -X POST "${ADMIN_URL}/admin/coupons/${COUPON_ID}/reset" | python3 -m json.tool
echo ""

echo "▶ 현재 상태:"
curl -s "${ADMIN_URL}/admin/coupons/${COUPON_ID}/status" | python3 -m json.tool
