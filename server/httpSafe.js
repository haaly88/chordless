/**
 * SSRF-resistant HTTP fetching.
 *
 * User-controlled URLs (addon bases, addon stream URLs, cover images) must
 * never let a caller reach loopback/private/link-local services. This module:
 *
 *  - rejects credentials in URLs and non-http(s) schemes,
 *  - resolves the hostname once and fails closed if *any* resolved address is
 *    non-public (the validated address is the one actually connected to, via
 *    a pinned DNS lookup — no TOCTOU window),
 *  - follows redirects manually, re-validating every hop.
 */
import dns from 'node:dns';
import net from 'node:net';
import { Agent, fetch as undiciFetch } from 'undici';

function ipv4ToInt(ip) {
  const parts = ip.split('.').map((p) => Number(p));
  if (parts.length !== 4 || parts.some((n) => !Number.isInteger(n) || n < 0 || n > 255)) return null;
  return ((parts[0] << 24) >>> 0) + (parts[1] << 16) + (parts[2] << 8) + parts[3];
}

function ipv4IntToString(n) {
  return `${(n >>> 24) & 255}.${(n >>> 16) & 255}.${(n >>> 8) & 255}.${n & 255}`;
}

/** Extract the embedded IPv4 address from an IPv4-mapped / NAT64 IPv6 address. */
function embeddedIpv4(ip) {
  const lower = String(ip || '').toLowerCase();
  const mapped = lower.match(/^::ffff:(\d+\.\d+\.\d+\.\d+)$/);
  if (mapped) return mapped[1];
  const mappedHex = lower.match(/^::ffff:([0-9a-f]{1,4}):([0-9a-f]{1,4})$/);
  if (mappedHex) {
    const hi = parseInt(mappedHex[1], 16);
    const lo = parseInt(mappedHex[2], 16);
    return ipv4IntToString(((hi << 16) | lo) >>> 0);
  }
  const nat64 = lower.match(/^64:ff9b::([0-9a-f]{1,4}):([0-9a-f]{1,4})$/);
  if (nat64) {
    const hi = parseInt(nat64[1], 16);
    const lo = parseInt(nat64[2], 16);
    return ipv4IntToString(((hi << 16) | lo) >>> 0);
  }
  return null;
}

/** True for loopback / private / link-local / reserved / multicast addresses. */
export function isPrivateIP(input) {
  const ip = String(input || '').trim();
  const family = net.isIP(ip);
  if (!family) return true; // fail closed

  const embedded = embeddedIpv4(ip);
  if (embedded) return isPrivateIP(embedded);

  if (family === 4) {
    const n = ipv4ToInt(ip);
    if (n === null) return true;
    const a = n >>> 24;
    const b = (n >>> 16) & 255;
    if (a === 0 || a === 10 || a === 127) return true;
    if (a === 100 && b >= 64 && b <= 127) return true; // CGNAT 100.64.0.0/10
    if (a === 169 && b === 254) return true; // link-local / cloud metadata
    if (a === 172 && b >= 16 && b <= 31) return true;
    if (a === 192 && b === 0) return true; // 192.0.0.0/24 + TEST-NET-1 handled below
    if (a === 192 && b === 168) return true;
    if (a === 198 && (b === 18 || b === 19)) return true; // benchmarking
    if (a === 198 && b === 51) return true; // TEST-NET-2
    if (a === 203 && b === 0) return true; // TEST-NET-3
    if (a >= 224) return true; // multicast + reserved + broadcast
    return false;
  }

  // IPv6
  const lower = ip.toLowerCase();
  if (lower === '::' || lower === '::1') return true;
  if (lower.startsWith('64:ff9b:')) return true; // NAT64 — embedded checks above cover mapped; block rest
  const firstGroup = parseInt(lower.split(':')[0] || '0', 16);
  if ((firstGroup & 0xffc0) === 0xfe80) return true; // fe80::/10 link-local
  if ((firstGroup & 0xfe00) === 0xfc00) return true; // fc00::/7 unique-local
  if ((firstGroup & 0xff00) === 0xff00) return true; // multicast
  if (lower.startsWith('2001:db8:') || lower.startsWith('2001:0db8:')) return true; // documentation
  if (lower.startsWith('100:')) return true; // discard-only 0100::/64 (best effort)
  return false;
}

/**
 * Validate a URL for outbound fetching. Throws on anything unsafe.
 * Returns the parsed URL.
 */
export function validatePublicUrl(raw) {
  let url;
  try {
    url = new URL(String(raw || ''));
  } catch {
    throw new Error('Invalid URL');
  }
  if (!/^https?:$/.test(url.protocol)) throw new Error('Only http/https URLs are allowed');
  if (url.username || url.password) throw new Error('URLs with credentials are not allowed');
  let host = url.hostname.toLowerCase().replace(/\.$/, '').replace(/^\[|\]$/g, '');
  if (!host || host === 'localhost' || host.endsWith('.local') || host.endsWith('.localhost')) {
    throw new Error('Local hosts are not allowed');
  }
  if (net.isIP(host) && isPrivateIP(host)) throw new Error('Private/reserved addresses are not allowed');
  return url;
}

/** DNS lookup that fails closed when any resolved address is non-public. */
function pinnedLookup(hostname, options, callback) {
  const host = String(hostname || '').replace(/\.$/, '');
  if (net.isIP(host)) {
    if (isPrivateIP(host)) {
      const err = new Error(`Blocked non-public address ${host}`);
      err.code = 'EBLOCKEDADDR';
      callback(err);
      return;
    }
    if (options?.all) callback(null, [{ address: host, family: net.isIP(host) }]);
    else callback(null, host, net.isIP(host));
    return;
  }
  dns.lookup(host, { all: true, verbatim: true }, (err, addresses) => {
    if (err) return callback(err);
    if (!addresses?.length) {
      const e = new Error(`No addresses for ${host}`);
      e.code = 'ENOTFOUND';
      return callback(e);
    }
    for (const a of addresses) {
      if (isPrivateIP(a.address)) {
        const blocked = new Error(`Blocked non-public address for ${host}`);
        blocked.code = 'EBLOCKEDADDR';
        return callback(blocked);
      }
    }
    if (options?.all) callback(null, addresses);
    else callback(null, addresses[0].address, addresses[0].family);
  });
}

const agent = new Agent({
  connect: { lookup: pinnedLookup },
  headersTimeout: 30_000,
  bodyTimeout: 0,
  keepAliveTimeout: 4_000,
  keepAliveMaxTimeout: 10_000,
});

const SENSITIVE_HEADERS = new Set(['authorization', 'cookie', 'proxy-authorization']);

function stripSensitiveOnCrossOrigin(headers, from, to) {
  if (from.origin === to.origin) return headers;
  const next = new Headers(headers);
  for (const key of [...next.keys()]) {
    if (SENSITIVE_HEADERS.has(key.toLowerCase())) next.delete(key);
  }
  return next;
}

/**
 * fetch() with SSRF protection and manual redirect handling.
 * Returns a standard undici Response.
 */
export async function safeFetch(rawUrl, init = {}) {
  const validate = init.validateUrl || validatePublicUrl;
  let current = validate(rawUrl);
  let headers = new Headers(init.headers || {});
  const maxRedirects = init.maxRedirects ?? 5;

  for (let hop = 0; hop <= maxRedirects; hop++) {
    const res = await undiciFetch(current, {
      ...init,
      headers,
      redirect: 'manual',
      dispatcher: agent,
    });
    if (!(res.status >= 300 && res.status < 400)) return res;
    const location = res.headers.get('location');
    try { await res.body?.cancel(); } catch { /* ignore */ }
    if (!location || hop === maxRedirects) return res;
    const next = validate(new URL(location, current).href);
    headers = stripSensitiveOnCrossOrigin(headers, current, next);
    current = next;
  }
  throw new Error('Too many redirects');
}

/** Read a response body with a hard size cap. */
export async function readBodyCapped(res, maxBytes) {
  if (!res.body) return Buffer.alloc(0);
  const declared = Number(res.headers.get('content-length') || 0);
  if (declared && declared > maxBytes) throw new Error('Response too large');
  const reader = res.body.getReader();
  const parts = [];
  let total = 0;
  for (;;) {
    const { done, value } = await reader.read();
    if (done) break;
    total += value.length;
    if (total > maxBytes) {
      try { await reader.cancel(); } catch { /* ignore */ }
      throw new Error('Response too large');
    }
    parts.push(Buffer.from(value));
  }
  return Buffer.concat(parts, total);
}

/** GET JSON with SSRF protection and a size cap. Returns {status, ok, json, url}. */
export async function safeFetchJson(rawUrl, { headers, timeoutMs = 15_000, maxBytes = 2 * 1024 * 1024 } = {}) {
  const res = await safeFetch(rawUrl, {
    headers,
    signal: AbortSignal.timeout(timeoutMs),
  });
  const text = (await readBodyCapped(res, maxBytes)).toString('utf8');
  let json = null;
  try { json = text ? JSON.parse(text) : null; } catch { json = null; }
  return { status: res.status, ok: res.ok, json, url: res.url, headers: res.headers };
}
