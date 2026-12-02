import http from 'k6/http';
import { check } from 'k6';
import { sleep } from 'k6';

const BASE_URL = __ENV.BASE_URL || 'http://host.docker.internal:8080';
const PAGE = Number(__ENV.PAGE || 0);
const PAGE_SIZE = Number(__ENV.PAGE_SIZE || 20);
const VUS = Number(__ENV.VUS || 50);
const DURATION = __ENV.DURATION || '1m';
const SUMMARY_PATH = __ENV.SUMMARY_PATH || '/results/summary.json';
const THINK_TIME_MS = Number(__ENV.THINK_TIME_MS || 500);

export const options = {
  setupTimeout: '90s',
  summaryTrendStats: ['avg', 'min', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
  scenarios: {
    browse_listing: {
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
  const response = http.get(listingUrl());
  check(response, {
    'warm product listing status is 200': (res) => res.status === 200,
    'warm product listing has items': (res) => hasItems(res),
  });
}

export default function () {
  const response = http.get(listingUrl());

  check(response, {
    'product listing status is 200': (res) => res.status === 200,
    'product listing is not rate limited': (res) => res.status !== 429,
    'product listing has items': (res) => hasItems(res),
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

function listingUrl() {
  return `${BASE_URL}/api/v1/products?page=${PAGE}&size=${PAGE_SIZE}`;
}

function hasItems(response) {
  try {
    const items = response.json('data.items');
    return Array.isArray(items) && items.length > 0;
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
    'Product listing browse benchmark',
    `requests=${requests}`,
    `failed_rate=${failedRate}`,
    `avg_ms=${avg}`,
    `p95_ms=${p95}`,
    `p99_ms=${p99}`,
    `think_time_ms=${THINK_TIME_MS}`,
    `page=${PAGE}`,
    `page_size=${PAGE_SIZE}`,
    '',
  ].join('\n');
}
