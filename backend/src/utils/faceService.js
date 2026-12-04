const axios = require('axios');

let lastWarmAttemptAt = 0;
let inFlightWarmPromise = null;

/**
 * Normalizes the face microservice base URL from FACE_SERVICE_URL.
 */
function getFaceServiceUrl() {
  let rawFaceUrl = (process.env.FACE_SERVICE_URL || 'http://127.0.0.1:8000').trim();
  if (!rawFaceUrl.startsWith('http://') && !rawFaceUrl.startsWith('https://')) {
    rawFaceUrl = `http://${rawFaceUrl}`;
  }
  return rawFaceUrl.replace(/\/+$/, '');
}

/**
 * Fires a throttled, non-blocking /health request to wake up the Python face service
 * ahead of live attendance checks without adding latency to callers.
 */
function warmFaceService({ force = false, minIntervalMs = 3 * 60 * 1000 } = {}) {
  const now = Date.now();
  if (inFlightWarmPromise) {
    return inFlightWarmPromise;
  }
  if (!force && lastWarmAttemptAt > 0 && now - lastWarmAttemptAt < minIntervalMs) {
    return Promise.resolve({ skipped: true });
  }

  lastWarmAttemptAt = now;
  const url = `${getFaceServiceUrl()}/health`;

  inFlightWarmPromise = axios
    .get(url, { timeout: 45000 })
    .then((res) => ({ ok: true, data: res.data }))
    .catch((err) => ({ ok: false, error: err.message }))
    .finally(() => {
      inFlightWarmPromise = null;
    });

  return inFlightWarmPromise;
}

function resetWarmStateForTests() {
  lastWarmAttemptAt = 0;
  inFlightWarmPromise = null;
}

module.exports = {
  getFaceServiceUrl,
  warmFaceService,
  resetWarmStateForTests,
};
