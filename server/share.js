/**
 * Shared playlists — in-memory link store (no auth, like Listen Together).
 * POST /api/share creates { id, url }; GET /api/share/:id returns the playlist.
 * Shares expire after 7 days. Single-process only (no Redis).
 */

const shares = new Map(); // id -> { name, tracks, createdAt }
const TTL_MS = 7 * 24 * 60 * 60 * 1000;
const MAX_SHARES = 1000; // bound memory; oldest evicted first (Map keeps insertion order)

function genId() {
  return Math.random().toString(36).slice(2, 10).toLowerCase();
}

function prune() {
  const t = Date.now();
  for (const [id, s] of shares) {
    if (t - s.createdAt > TTL_MS) shares.delete(id);
  }
}

setInterval(prune, 60 * 60 * 1000).unref?.();

function sanitizeTrack(raw) {
  if (!raw || typeof raw !== 'object') return null;
  const id = String(raw.id || '').slice(0, 256);
  if (!id) return null;
  const str = (v, max) => (v == null ? '' : String(v).slice(0, max));
  const duration = Number(raw.duration);
  return {
    id,
    title: str(raw.title, 300),
    artist: str(raw.artist, 300),
    album: str(raw.album, 300),
    kind: str(raw.kind, 32) || 'track',
    duration: Number.isFinite(duration) && duration > 0 ? duration : 0,
    thumbnail: str(raw.thumbnail, 1000),
    browseId: str(raw.browseId, 256) || undefined,
    isAddon: Boolean(raw.isAddon),
    addonBase: str(raw.addonBase, 500),
    audioQuality: str(raw.audioQuality, 64),
  };
}

export function createShare(playlist) {
  const name = String(playlist?.name || 'Shared playlist').slice(0, 120);
  const rawTracks = Array.isArray(playlist?.tracks) ? playlist.tracks.slice(0, 200) : [];
  const tracks = rawTracks.map(sanitizeTrack).filter(Boolean);
  if (!tracks.length) return null;
  let id = genId();
  while (shares.has(id)) id = genId();
  shares.set(id, { name, tracks, createdAt: Date.now() });
  while (shares.size > MAX_SHARES) {
    shares.delete(shares.keys().next().value);
  }
  return { id, name, tracks: tracks.length };
}

export function getShare(id) {
  const key = String(id || '').toLowerCase();
  const s = shares.get(key);
  if (!s) return null;
  if (Date.now() - s.createdAt > TTL_MS) {
    shares.delete(key);
    return null;
  }
  return { name: s.name, tracks: s.tracks, createdAt: s.createdAt };
}
