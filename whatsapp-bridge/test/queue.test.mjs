import { test } from 'node:test';
import { strict as assert } from 'node:assert';
import { appendFileSync, mkdtempSync, rmSync } from 'node:fs';
import { join } from 'node:path';
import { tmpdir } from 'node:os';
import { Inbox, incomingText } from '../queue.mjs';

test('cursor survives restart and duplicate WA messages do not repeat', () => {
  const dir = mkdtempSync(join(tmpdir(), 'omni-wa-'));
  try {
    const path = join(dir, 'inbox.jsonl');
    const inbox = new Inbox(path, 2);
    assert.equal(inbox.add({ waKey: 'a', body: 'first' }).id, 1);
    assert.equal(inbox.add({ waKey: 'a', body: 'first' }), null);
    inbox.add({ waKey: 'b', body: 'second' });
    inbox.add({ waKey: 'c', body: 'third' });
    inbox.add({ waKey: 'e', body: 'extra' });
    inbox.add({ waKey: 'f', body: 'extra' });
    appendFileSync(path, '{"broken":');
    const restored = new Inbox(path, 2);
    assert.deepEqual(restored.list(3).map(item => item.id), [4, 5]);
    assert.throws(() => restored.list(-1), /Invalid cursor/);
    assert.equal(restored.add({ waKey: 'd', body: 'fourth' }).id, 6);
    assert.throws(() => restored.list(1), /Cursor expired/);
  } finally { rmSync(dir, { recursive: true, force: true }); }
});

test('only owner chat text is eligible; sent replies are excluded', () => {
  const make = (jid, id, fromMe = false) => ({
    key: { remoteJid: jid, id, fromMe }, message: { conversation: ' !help ' }
  });
  assert.equal(incomingText(make('999@s.whatsapp.net', 'a'), '201234'), null);
  assert.equal(incomingText(make('201234@g.us', 'b'), '201234'), null);
  assert.equal(incomingText(make('201234@s.whatsapp.net', 'c', true), '201234', new Set(['c'])), null);
  assert.equal(incomingText(make('201234@s.whatsapp.net', 'd'), '+201234').body, '!help');
});

test('owner media without text is retained and other conversations are rejected', () => {
  for (const type of ['stickerMessage', 'imageMessage', 'videoMessage']) {
    const message = { key: { remoteJid: '201234@s.whatsapp.net', id: type },
      message: { [type]: { mimetype: 'test/type', url: 'https://example.invalid/media' } } };
    const accepted = incomingText(message, '201234');
    assert.equal(accepted.body, '');
    assert.equal(accepted.media.type, type);
    assert.deepEqual(accepted.media.payload, message.message[type]);
    message.key.remoteJid = '999@s.whatsapp.net';
    assert.equal(incomingText(message, '201234'), null);
  }
});

function inboxPath(t) {
  const dir = mkdtempSync(join(tmpdir(), 'omni-wa-'));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  return join(dir, 'inbox.jsonl');
}

test('a complete last record without newline survives another append and restart', t => {
  const path = inboxPath(t);
  appendFileSync(path, JSON.stringify({ id: 7, waKey: 'first' }));
  const inbox = new Inbox(path);
  assert.equal(inbox.add({ waKey: 'second' }).id, 8);
  const restored = new Inbox(path);
  assert.deepEqual(restored.list(0).map(item => item.id), [7, 8]);
  assert.equal(restored.add({ waKey: 'second' }), null);
});

test('repair preserves valid records within the compaction grace window', t => {
  const path = inboxPath(t);
  const inbox = new Inbox(path, 2);
  for (const waKey of ['a', 'b', 'c']) inbox.add({ waKey });
  appendFileSync(path, '{"id":');
  assert.deepEqual(new Inbox(path, 2).list(0).map(item => item.id), [1, 2, 3]);
});

test('page cursors cover the backlog exactly once and stop at the last delivered ID', t => {
  const inbox = new Inbox(inboxPath(t));
  for (let i = 1; i <= 103; i++) inbox.add({ waKey: String(i) });
  const seen = [];
  let after = 0;
  for (const expected of [50, 100, 103, 103]) {
    const { messages, cursor } = inbox.page(after);
    assert.equal(cursor, expected);
    seen.push(...messages.map(item => item.id));
    after = cursor;
  }
  assert.deepEqual(seen, Array.from({ length: 103 }, (_, i) => i + 1));
});

test('a cursor from a replaced inbox expires and zero resumes at the first record', t => {
  const inbox = new Inbox(inboxPath(t));
  assert.throws(() => inbox.list(12), { code: 'CURSOR_EXPIRED', oldest: 1 });
  inbox.add({ waKey: 'new' });
  assert.throws(() => inbox.list(12), { code: 'CURSOR_EXPIRED', oldest: 1 });
  assert.equal(inbox.list(0)[0].waKey, 'new');
  for (const invalid of [-1, 1.2, NaN, Infinity]) {
    assert.throws(() => inbox.list(invalid), { status: 400 });
  }
});
