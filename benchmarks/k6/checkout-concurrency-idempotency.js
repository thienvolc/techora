import http from 'k6/http';
import { check } from 'k6';
import { Counter } from 'k6/metrics';

const BASE_URL = __ENV.BASE_URL || 'http://host.docker.internal:8080';
const SUMMARY_PATH = __ENV.SUMMARY_PATH || '/results/summary.json';
const DATA_PATH = __ENV.DATA_PATH || '/results/seed-data.json';
const RUN_ID = __ENV.RUN_ID || 'run-1';

const seedData = JSON.parse(open(DATA_PATH));
const OVERSELL_USERS = seedData.oversellUsers;
const IDEM_USER = seedData.idempotencyUser;
const IDEM_VUS = Number(__ENV.IDEM_VUS || 50);

const oversellSuccess = new Counter('oversell_checkout_2xx');
const oversellRejected = new Counter('oversell_checkout_non_2xx');
const idemSuccess = new Counter('idempotency_checkout_2xx');
const idemRejected = new Counter('idempotency_checkout_non_2xx');

export const options = {
  summaryTrendStats: ['avg', 'min', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
  scenarios: {
    oversell_storm: {
      executor: 'per-vu-iterations',
      vus: OVERSELL_USERS.length,
      iterations: 1,
      startTime: '0s',
      exec: 'oversellCheckout',
    },
    idempotency_storm: {
      executor: 'per-vu-iterations',
      vus: IDEM_VUS,
      iterations: 1,
      startTime: '5s',
      exec: 'idempotencyCheckout',
    },
  },
};

export function oversellCheckout() {
  const user = OVERSELL_USERS[__VU - 1];
  const res = http.post(`${BASE_URL}/api/v1/orders/`, null, {
    headers: {
      Authorization: `Bearer ${user.token}`,
      'Idempotency-Key': `oversell-${RUN_ID}-vu-${__VU}`,
    },
  });

  if (res.status >= 200 && res.status < 300) {
    oversellSuccess.add(1);
  } else {
    oversellRejected.add(1);
  }

  check(res, {
    'oversell response is 200 or controlled 4xx': (r) =>
      r.status === 200 || (r.status >= 400 && r.status < 500),
  });
}

export function idempotencyCheckout() {
  const res = http.post(`${BASE_URL}/api/v1/orders/`, null, {
    headers: {
      Authorization: `Bearer ${IDEM_USER.token}`,
      'Idempotency-Key': `idem-storm-${RUN_ID}`,
    },
  });

  if (res.status >= 200 && res.status < 300) {
    idemSuccess.add(1);
  } else {
    idemRejected.add(1);
  }

  check(res, {
    'idempotency response is 200 or controlled 4xx': (r) =>
      r.status === 200 || (r.status >= 400 && r.status < 500),
  });
}

export function handleSummary(data) {
  return {
    [SUMMARY_PATH]: JSON.stringify(data, null, 2),
  };
}
