/**
 * Listen Together — in-memory room state.
 *
 * The room code is only the join locator. Every member additionally gets a
 * secret token at join time; all state/chat/presence operations require that
 * token, and the host's member id is never exposed to unauthenticated
 * callers. Host is the source of truth for playback. Rooms expire after 2h
 * idle. Single-process only (no Redis).
 */
import { createHash, randomBytes, timingSafeEqual } from 'node:crypto';

const rooms = new Map(); // code -> room
const TTL_MS = 2 * 60 * 60 * 1000;
const MAX_ROOMS = 200; // bound memory; oldest evicted first (Map keeps insertion order)
const CODE_ALPHABET = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
const CODE_LENGTH = 8;

function randomCode() {
  const bytes = randomBytes(CODE_LENGTH);
  let code = '';
  for (let i = 0; i < CODE_LENGTH; i++) code += CODE_ALPHABET[bytes[i] % CODE_ALPHABET.length];
  return code;
}

function uid() {
  return randomBytes(12).toString('hex');
}

function newToken() {
  return randomBytes(32).toString('base64url');
}

function tokenHash(token) {
  return createHash('sha256').update(String(token || '')).digest();
}

function tokenMatches(member, token) {
  if (!member?.tokenHash || !token) return false;
  const given = tokenHash(token);
  const stored = Buffer.from(member.tokenHash, 'hex');
  return given.length === stored.length && timingSafeEqual(given, stored);
}

function authorize(room, memberId, token) {
  if (!room || !memberId) return null;
  const member = room.members.get(memberId);
  if (!member || !tokenMatches(member, token)) return null;
  return member;
}

function now() { return Date.now(); }

function prune() {
  const t = now();
  for (const [code, r] of rooms) {
    if (t - (r.lastSeen || r.createdAt) > TTL_MS) rooms.delete(code);
  }
}

setInterval(prune, 5 * 60 * 1000).unref?.();

function publicRoom(room, viewerId = null) {
  const members = [...room.members.values()].map((m) => {
    const presence = room.presence.get(m.id);
    return { id: m.id, name: m.name, joinedAt: m.joinedAt, isHost: m.id === room.hostId, track: presence?.track || null };
  });
  return {
    code: room.code,
    members,
    // Deliberately no hostId: host identity is available to authenticated
    // members via members[].isHost, and to the viewer via viewerIsHost.
    viewerIsHost: viewerId ? viewerId === room.hostId : false,
    createdAt: room.createdAt,
    state: room.state,
    messages: (room.messages || []).slice(-50),
  };
}

function addMember(room, name) {
  const memberId = uid();
  const memberToken = newToken();
  const cleanName = String(name || 'Guest').trim().slice(0, 40) || 'Guest';
  room.members.set(memberId, {
    id: memberId,
    name: cleanName,
    joinedAt: now(),
    tokenHash: tokenHash(memberToken).toString('hex'),
  });
  room.lastSeen = now();
  return { memberId, memberToken };
}

export function createRoom(name) {
  prune();
  let code = randomCode();
  let guard = 0;
  while (rooms.has(code) && guard++ < 20) code = randomCode();
  const room = {
    code,
    hostId: null,
    members: new Map(),
    state: { track: null, queue: [], index: -1, isPlaying: false, currentTime: 0, updatedAt: now(), version: 0 },
    messages: [],
    presence: new Map(),
    createdAt: now(),
    lastSeen: now(),
  };
  const { memberId, memberToken } = addMember(room, name);
  room.hostId = memberId;
  rooms.set(code, room);
  while (rooms.size > MAX_ROOMS) rooms.delete(rooms.keys().next().value);
  return { code, memberId, memberToken, host: true, room: publicRoom(room, memberId) };
}

export function joinRoom(code, name) {
  prune();
  const r = rooms.get(String(code || '').trim().toUpperCase());
  if (!r) return null;
  if (r.members.size >= 12) return { error: 'Room is full (max 12).' };
  const { memberId, memberToken } = addMember(r, name);
  return { code: r.code, memberId, memberToken, host: false, room: publicRoom(r, memberId) };
}

export function getRoom(code, memberId, token) {
  const r = rooms.get(String(code || '').trim().toUpperCase());
  if (!r) return null;
  const member = authorize(r, memberId, token);
  if (!member) return null;
  r.lastSeen = now();
  return publicRoom(r, memberId);
}

export function pushState(code, memberId, token, patch) {
  const r = rooms.get(String(code || '').trim().toUpperCase());
  if (!r) return null;
  if (!authorize(r, memberId, token)) return null;
  // Only host can push authoritative state; guests may send lightweight pings (ignored).
  if (memberId !== r.hostId) return publicRoom(r, memberId);
  const allowed = ['track', 'queue', 'index', 'isPlaying', 'currentTime'];
  // Bound the payload: guests poll this every 1.5s, so an unbounded queue
  // would balloon both server RAM and every poll response.
  const sanitized = {};
  if (patch && typeof patch === 'object') {
    for (const k of allowed) {
      if (!(k in patch)) continue;
      if (k === 'queue') {
        sanitized.queue = Array.isArray(patch.queue) ? patch.queue.slice(0, 200) : [];
      } else if (k === 'track') {
        sanitized.track = patch.track && typeof patch.track === 'object'
          ? { id: String(patch.track.id || ''), title: String(patch.track.title || '').slice(0, 200), artist: String(patch.track.artist || '').slice(0, 200), thumbnail: String(patch.track.thumbnail || '').slice(0, 500), duration: Number(patch.track.duration) || 0 }
          : null;
      } else {
        sanitized[k] = patch[k];
      }
    }
  }
  if (JSON.stringify(sanitized).length > 100 * 1024) return { error: 'State too large (max 100KB).' };
  // Clamp numeric state — a malformed host must never drive guest seeks
  // to NaN/negative/huge values.
  if ('index' in sanitized) {
    sanitized.index = Number.isInteger(sanitized.index)
      ? Math.max(0, Math.min(sanitized.index, Math.max(0, (sanitized.queue?.length ?? r.state.queue?.length ?? 1) - 1)))
      : -1;
  }
  if ('currentTime' in sanitized) {
    sanitized.currentTime = Math.max(0, Math.min(24 * 3600, Number(sanitized.currentTime) || 0));
  }
  if ('isPlaying' in sanitized) sanitized.isPlaying = Boolean(sanitized.isPlaying);
  for (const k of allowed) {
    if (k in sanitized) r.state[k] = sanitized[k];
  }
  r.state.updatedAt = now();
  r.state.version += 1;
  r.lastSeen = now();
  return publicRoom(r, memberId);
}

export function pushPresence(code, memberId, token, track) {
  const r = rooms.get(String(code || '').trim().toUpperCase());
  if (!r) return null;
  const member = authorize(r, memberId, token);
  if (!member) return null;
  if (track && track.id) {
    r.presence.set(memberId, {
      track: { id: String(track.id), title: String(track.title || '').slice(0, 200), artist: String(track.artist || '').slice(0, 200), thumbnail: String(track.thumbnail || '').slice(0, 500) },
      at: now(),
    });
  } else {
    r.presence.delete(memberId);
  }
  r.lastSeen = now();
  return publicRoom(r, memberId);
}

export function pushChat(code, memberId, token, text) {
  const r = rooms.get(String(code || '').trim().toUpperCase());
  if (!r) return null;
  const member = authorize(r, memberId, token);
  if (!member) return null;
  const msg = String(text || '').trim().slice(0, 200);
  if (!msg) return publicRoom(r, memberId);
  r.messages.push({ id: uid(), memberId, name: member.name, text: msg, at: now() });
  if (r.messages.length > 50) r.messages = r.messages.slice(-50);
  r.lastSeen = now();
  return publicRoom(r, memberId);
}

export function leaveRoom(code, memberId, token) {
  const r = rooms.get(String(code || '').trim().toUpperCase());
  if (!r) return { left: true };
  if (!authorize(r, memberId, token)) return { left: false, error: 'Unauthorized' };
  r.members.delete(memberId);
  r.presence.delete(memberId);
  if (memberId === r.hostId) {
    const next = [...r.members.values()].sort((a, b) => a.joinedAt - b.joinedAt)[0];
    if (!next) {
      rooms.delete(r.code);
      return { left: true, closed: true };
    }
    r.hostId = next.id;
  }
  r.lastSeen = now();
  return { left: true, room: publicRoom(r, memberId) };
}
