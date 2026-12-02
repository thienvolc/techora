import http from 'k6/http';
import { check } from 'k6';
import { sleep } from 'k6';

const BASE_URL = __ENV.BASE_URL || 'http://host.docker.internal:8080';
const HOT_SET_SIZE = Number(__ENV.HOT_SET_SIZE || 100);
const VUS = Number(__ENV.VUS || 50);
const DURATION = __ENV.DURATION || '1m';
const SUMMARY_PATH = __ENV.SUMMARY_PATH || '/results/summary.json';
const THINK_TIME_MS = Number(__ENV.THINK_TIME_MS || 500);

export const options = {
  summaryTrendStats: ['avg', 'min', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
  scenarios: {
    hot_read: {
      executor: 'constant-vus',
      vus: VUS,
      duration: DURATION,
    },
  },
  thresholds: {
    http_req_failed: ['rate==0'],
    checks: ['rate==1'],
  },
};

export function setup() {
  const slugs = Array.from({ length: HOT_SET_SIZE }, (_, index) => benchmarkSlug(index + 1));

  for (const slug of slugs) {
    const response = http.get(productUrl(slug));
    check(response, {
      'warm product detail status is 200': (res) => res.status === 200,
      'warm product detail has data': (res) => hasResponseData(res),
    });
  }

  return { slugs };
}

export default function (data) {
  const slug = data.slugs[Math.floor(Math.random() * data.slugs.length)];
  const response = http.get(productUrl(slug));

  check(response, {
    'product detail status is 200': (res) => res.status === 200,
    'product detail is not rate limited': (res) => res.status !== 429,
    'product detail has data': (res) => hasResponseData(res),
  });

  if (THINK_TIME_MS > 0) {
    sleep(THINK_TIME_MS / 1000);
  }
}

export function handleSummary(data) {
  return {
    stdout: summaryText(data),
    [SUMMARY_PATH]: JSON.stringify(data, null, 2),
  };
}

function productUrl(slug) {
  return `${BASE_URL}/api/v1/products/${slug}`;
}

function benchmarkSlug(index) {
  return `benchmark-product-${String(index).padStart(5, '0')}`;
}

function hasResponseData(response) {
  try {
    return response.json('data') !== undefined && response.json('data') !== null;
  } catch (error) {
    return false;
  }
}

function summaryText(data) {
  const requests = data.metrics.http_reqs?.values?.count ?? 0;
  const failedRate = data.metrics.http_req_failed?.values?.rate ?? 0;
  const avg = data.metrics.http_req_duration?.values?.avg ?? 0;
  const p95 = data.metrics.http_req_duration?.values?.['p(95)'] ?? 0;
  const p99 = data.metrics.http_req_duration?.values?.['p(99)'] ?? 0;

  return [
    'Product detail hot-read benchmark',
    `requests=${requests}`,
    `failed_rate=${failedRate}`,
    `avg_ms=${avg}`,
    `p95_ms=${p95}`,
    `p99_ms=${p99}`,
    `think_time_ms=${THINK_TIME_MS}`,
    '',
  ].join('\n');
}
