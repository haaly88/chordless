import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createRoom, joinRoom, getRoom, pushState, pushChat, leaveRoom } from '../server/together.js';

test('createRoom mints an 8-char code and a secret member token', () => {
  const { code, memberId, memberToken } = createRoom('Host');
  assert.match(code, /^[A-Z2-9]{8}$/);
  assert.ok(memberId);
  assert.ok(memberToken.length >= 32);
});

test('unauthenticated callers cannot read the room or impersonate the host', () => {
  const { code, memberId } = createRoom('Host');
  // No token at all:
  assert.equal(getRoom(code, undefined, undefined), null);
  assert.equal(getRoom(code, memberId, undefined), null);
  assert.equal(getRoom(code, memberId, 'wrong-token'), null);
  assert.equal(pushState(code, memberId, 'wrong-token', { isPlaying: true }), null);
});

test('hostId is never exposed on the public room payload', () => {
  const { code, memberId, memberToken, room } = createRoom('Host');
  assert.equal('hostId' in room, false);
  assert.equal(room.viewerIsHost, true);
  const guest = joinRoom(code, 'Guest');
  assert.equal(guest.room.viewerIsHost, false);
  const hostView = getRoom(code, memberId, memberToken);
  assert.equal('hostId' in hostView, false);
  assert.equal(hostView.members.filter((m) => m.isHost).length, 1);
});

test('only the host token can push playback state', () => {
  const host = createRoom('Host');
  const guest = joinRoom(host.code, 'Guest');
  // Guest push is a no-op (returns the room, state unchanged).
  const after = pushState(host.code, guest.memberId, guest.memberToken, { isPlaying: true, currentTime: 999 });
  assert.equal(after.state.isPlaying, false);
  // Host push works.
  const pushed = pushState(host.code, host.memberId, host.memberToken, { isPlaying: true, currentTime: 42 });
  assert.equal(pushed.state.isPlaying, true);
  assert.equal(pushed.state.currentTime, 42);
});

test('host state is clamped to sane ranges', () => {
  const host = createRoom('Host');
  const pushed = pushState(host.code, host.memberId, host.memberToken, { currentTime: -50, index: 3.5 });
  assert.equal(pushed.state.currentTime, 0);
  assert.equal(pushed.state.index, -1);
});

test('chat requires a valid token and is capped', () => {
  const host = createRoom('Host');
  assert.equal(pushChat(host.code, host.memberId, 'bad', 'hello'), null);
  const room = pushChat(host.code, host.memberId, host.memberToken, 'x'.repeat(500));
  assert.equal(room.messages.at(-1).text.length, 200);
});

test('leaveRoom requires the member token', () => {
  const host = createRoom('Host');
  assert.deepEqual(leaveRoom(host.code, host.memberId, 'bad'), { left: false, error: 'Unauthorized' });
  assert.equal(leaveRoom(host.code, host.memberId, host.memberToken).left, true);
});
