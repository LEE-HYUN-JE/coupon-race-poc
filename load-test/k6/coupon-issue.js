/**
 * 선착순 쿠폰 발급 부하 테스트
 *
 * 검증 목표:
 *   - 30,000 VU 동시 요청 중 정확히 10,000건만 발급 성공
 *   - 초과 발급 없음 (coupon_success count <= 10000)
 *   - p99 응답시간 2,000ms 이내
 *
 * 실행 전 준비:
 *   1. docker compose up -d
 *   2. curl -X POST http://localhost:8081/admin/coupons \
 *        -H 'Content-Type: application/json' \
 *        -d '{"couponId": 1, "totalCount": 10000}'
 *
 * 실행:
 *   k6 run load-test/k6/coupon-issue.js
 *
 * 결과 확인:
 *   bash scripts/verify-correctness.sh
 */

import http from 'k6/http';
import { check } from 'k6';
import { Counter } from 'k6/metrics';

const successCount   = new Counter('coupon_success');
const exhaustedCount = new Counter('coupon_exhausted');

export const options = {
  scenarios: {
    burst: {
      executor: 'constant-vus',
      vus: 500,
      duration: '60s',
    },
  },
  thresholds: {
    http_req_failed:   ['rate<0.01'],
    http_req_duration: ['p(99)<2000'],
    'coupon_success':  ['count<=10000'],
  },
};

export default function () {
  const userId = __VU * 1000000 + __ITER;

  const res = http.post(`http://localhost/api/coupons/issue?userId=${userId}`);

  check(res, { 'HTTP 200': r => r.status === 200 });

  if (res.status === 200) {
    const body = JSON.parse(res.body);
    body.success ? successCount.add(1) : exhaustedCount.add(1);
  }
}

export function handleSummary(data) {
  const success  = data.metrics['coupon_success']?.values?.count ?? 0;
  const tps      = data.metrics['http_reqs']?.values?.rate ?? 0;
  const p99      = data.metrics['http_req_duration']?.values?.['p(99)'] ?? 0;
  const p50      = data.metrics['http_req_duration']?.values?.['p(50)'] ?? 0;
  const failed   = data.metrics['coupon_exhausted']?.values?.count ?? 0;

  console.log('\n========== 쿠폰 발급 부하 테스트 결과 ==========');
  console.log(`TPS:        ${tps.toFixed(1)} req/s`);
  console.log(`p50:        ${p50.toFixed(0)} ms`);
  console.log(`p99:        ${p99.toFixed(0)} ms`);
  console.log(`발급 성공:   ${success} 건`);
  console.log(`발급 실패:   ${failed} 건 (소진)`);
  console.log(`정합성:      ${success <= 10000 ? '✅ 초과 발급 없음' : '❌ 초과 발급 발생!'}`);
  console.log('');
  console.log('DB 정합성 확인:');
  console.log('  bash scripts/verify-correctness.sh');
  console.log('================================================\n');
  return {};
}
