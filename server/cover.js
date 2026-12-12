/**
 * Cover-image proxy — fetches remote artwork server-side so the client
 * can draw it to a <canvas> (for dynamic color extraction) without
 * cross-origin tainting. Host-whitelisted, size- and memory-bounded.
 */
import { safeFetch, readBodyCapped, validatePublicUrl } from './httpSafe.js';

const ALLOWED_HOSTS = new Set([
  'yt3.googleusercontent.com',
  'yt4.googleusercontent.com',
  'lh3.googleusercontent.com',
  'i.ytimg.com',
  'img.youtube.com',
]);

const MAX_ITEM_BYTES = 5 * 1024 * 1024;
const MAX_CACHE_BYTES = 64 * 1024 * 1024;
const MAX_CACHE_ITEMS = 200;
const MAX_REDIRECTS = 3;

const cache = new Map(); // href -> { body, contentType }
let cacheBytes = 0;

function cacheGet(key) {
  const hit = cache.get(key);
  if (!hit) return undefined;
  cache.delete(key);
  cache.set(key, hit);
  return hit;
}

function cacheSet(key, value) {
  const size = value.body.length;
  if (size > MAX_ITEM_BYTES) return;
  const existing = cache.get(key);
  if (existing) cacheBytes -= existing.body.length;
  cache.delete(key);
  while (cache.size >= MAX_CACHE_ITEMS || cacheBytes + size > MAX_CACHE_BYTES) {
    const oldest = cache.keys().next().value;
    if (oldest === undefined) break;
    cacheBytes -= cache.get(oldest).body.length;
    cache.delete(oldest);
  }
  cache.set(key, value);
  cacheBytes += size;
}

function validateCoverUrl(raw) {
  const url = validatePublicUrl(raw);
  if (url.protocol !== 'https:' || !ALLOWED_HOSTS.has(url.hostname.toLowerCase())) {
    throw new Error('Host not allowed');
  }
  return url;
}

export async function coverImage(req, res) {
  const raw = String(req.query.url || '');
  let url;
  try {
    url = validateCoverUrl(raw);
  } catch {
    return res.status(400).json({ error: 'Invalid url' });
  }

  const cached = cacheGet(url.href);
  if (cached) {
    res.setHeader('Content-Type', cached.contentType);
    res.setHeader('Cache-Control', 'public, max-age=86400');
    res.setHeader('Access-Control-Allow-Origin', '*');
    return res.send(cached.body);
  }

  try {
    const upstream = await safeFetch(url.href, {
      headers: {
        'User-Agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36',
        Accept: '*/*',
        'Accept-Encoding': 'identity',
      },
      signal: AbortSignal.timeout(15000),
      maxRedirects: MAX_REDIRECTS,
      validateUrl: validateCoverUrl,
    });
    if (!upstream.ok) return res.status(502).json({ error: `Cover fetch failed (HTTP ${upstream.status})` });
    const contentType = upstream.headers.get('content-type') || 'image/jpeg';
    if (!/^image\/(jpeg|png|webp|gif)$/i.test(contentType)) {
      return res.status(502).json({ error: 'Cover is not an image' });
    }
    const buf = await readBodyCapped(upstream, MAX_ITEM_BYTES);
    cacheSet(url.href, { body: buf, contentType });
    res.setHeader('Content-Type', contentType);
    res.setHeader('Cache-Control', 'public, max-age=86400');
    res.setHeader('Access-Control-Allow-Origin', '*');
    res.send(buf);
  } catch (e) {
    if (String(e?.message || '').includes('too large')) {
      return res.status(413).json({ error: 'Cover too large' });
    }
    res.status(502).json({ error: 'Cover fetch failed' });
  }
}
