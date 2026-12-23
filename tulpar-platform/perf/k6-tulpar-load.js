import http from 'k6/http';
import { check, sleep } from 'k6';

export const options = {
  stages: [
    { duration: '15s', target: 25 },
    { duration: '45s', target: 100 },
    { duration: '15s', target: 0 },
  ],
  thresholds: {
    http_req_duration: ['p(95)<250'],
    http_req_failed: ['rate<0.01'],
  },
};

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const COMMUTER_TOKEN = __ENV.COMMUTER_JWT || '';

export default function () {
  if (!COMMUTER_TOKEN) {
    const res = http.get(`${BASE_URL}/actuator/health/readiness`);
    check(res, { 'readiness 200': (r) => r.status === 200 });
    sleep(0.5);
    return;
  }

  const headers = {
    Authorization: `Bearer ${COMMUTER_TOKEN}`,
    'Content-Type': 'application/json',
    'Accept-Language': 'en',
  };

  const nearbyRes = http.get(
    `${BASE_URL}/api/v1/entry-points/nearby?lat=42.81842&lng=74.62891&radiusMeters=500`,
    { headers }
  );
  check(nearbyRes, { 'nearby entry-points 200': (r) => r.status === 200 });

  const quotePayload = JSON.stringify({
    orderType: 'SINGLE',
    womenOnly: false,
    stops: [
      { sequence: 0, type: 'PICKUP', lat: 42.81842, lng: 74.62891, address: 'Asanbay Gate 2' },
      { sequence: 1, type: 'DROPOFF', lat: 42.87592, lng: 74.60371, address: 'Chuy Ave 148' },
    ],
  });
  const quoteRes = http.post(`${BASE_URL}/api/v1/pricing/quote`, quotePayload, { headers });
  check(quoteRes, { 'quote 200': (r) => r.status === 200 });

  const activeRes = http.get(`${BASE_URL}/api/v1/trips/active`, { headers });
  check(activeRes, { 'active trip 200 or 204': (r) => r.status === 200 || r.status === 204 });

  sleep(1);
}
