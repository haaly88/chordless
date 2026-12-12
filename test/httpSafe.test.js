import { test } from 'node:test';
import assert from 'node:assert/strict';
import { isPrivateIP, validatePublicUrl } from '../server/httpSafe.js';

test('isPrivateIP blocks loopback, private, link-local and metadata ranges', () => {
  for (const ip of [
    '127.0.0.1', '10.0.0.5', '172.16.0.1', '172.31.255.255', '192.168.1.1',
    '169.254.169.254', '100.64.0.1', '0.0.0.0', '224.0.0.1', '255.255.255.255',
    '::1', '::', 'fe80::1', 'fd00::1', 'ff02::1',
    '::ffff:127.0.0.1', '::ffff:7f00:1', '::ffff:a9fe:a9fe',
  ]) {
    assert.equal(isPrivateIP(ip), true, `${ip} must be blocked`);
  }
});

test('isPrivateIP allows public addresses', () => {
  for (const ip of ['8.8.8.8', '1.1.1.1', '93.184.216.34', '172.32.0.1', '2606:4700:4700::1111']) {
    assert.equal(isPrivateIP(ip), false, `${ip} must be allowed`);
  }
});

test('isPrivateIP fails closed on garbage input', () => {
  assert.equal(isPrivateIP(''), true);
  assert.equal(isPrivateIP('not-an-ip'), true);
  assert.equal(isPrivateIP('localhost'), true);
});

test('validatePublicUrl rejects local and credentialed URLs', () => {
  assert.throws(() => validatePublicUrl('http://localhost:3001/api'));
  assert.throws(() => validatePublicUrl('http://localhost.:3001/api'));
  assert.throws(() => validatePublicUrl('http://127.0.0.1:3001/'));
  assert.throws(() => validatePublicUrl('http://[::ffff:7f00:1]:3001/'));
  assert.throws(() => validatePublicUrl('http://169.254.169.254/latest/meta-data/'));
  assert.throws(() => validatePublicUrl('https://user:pass@example.com/'));
  assert.throws(() => validatePublicUrl('ftp://example.com/file'));
  assert.throws(() => validatePublicUrl('not a url'));
  assert.throws(() => validatePublicUrl('http://printer.local/'));
});

test('validatePublicUrl accepts ordinary public URLs', () => {
  const url = validatePublicUrl('https://example.com/path?q=1');
  assert.equal(url.hostname, 'example.com');
  const ipUrl = validatePublicUrl('http://8.8.8.8/');
  assert.equal(ipUrl.hostname, '8.8.8.8');
});
