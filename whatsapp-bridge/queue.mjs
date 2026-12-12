import { appendFileSync, mkdirSync, readFileSync, renameSync, writeFileSync } from 'node:fs';
import { dirname } from 'node:path';

/** Append-only local inbox. IDs are monotonic across restarts; duplicate WA keys are ignored. */
export class Inbox {
  constructor(path, maxEntries = 5000) {
    this.path = path;
    this.maxEntries = maxEntries;
    mkdirSync(dirname(path), { recursive: true, mode: 0o700 });
    this.items = [];
    let damagedTail = false;
    try {
      const contents = readFileSync(path, 'utf8');
      damagedTail = contents.length > 0 && !contents.endsWith('\n');
      for (const line of contents.split('\n')) {
        if (!line) continue;
        try {
          const item = JSON.parse(line);
          if (Number.isSafeInteger(item.id) && item.id > 0) this.items.push(item);
        } catch { damagedTail = true; }
      }
    } catch (error) {
      if (error.code !== 'ENOENT') throw error;
    }
    this.items.sort((a, b) => a.id - b.id);
    this.nextId = (this.items.at(-1)?.id ?? 0) + 1;
    this.keys = new Set(this.items.map(item => item.waKey));
    if (damagedTail) this.rewrite(this.items);
  }

  add(message) {
    if (!message.waKey || this.keys.has(message.waKey)) return null;
    const item = { ...message, id: this.nextId, timestamp: Date.now() };
    appendFileSync(this.path, `${JSON.stringify(item)}\n`, { mode: 0o600 });
    this.items.push(item);
    this.keys.add(item.waKey);
    this.nextId++;
    if (this.items.length > this.maxEntries + Math.min(500, this.maxEntries)) this.compact();
    return item;
  }

  list(after, limit = 50) {
    if (!Number.isSafeInteger(after) || after < 0) throw Object.assign(new Error('Invalid cursor'), { status: 400 });
    const oldest = this.items[0]?.id ?? this.nextId;
    if (after >= this.nextId || (after !== 0 && after < oldest - 1)) {
      const error = new Error('Cursor expired; restart at the oldest available message');
      error.code = 'CURSOR_EXPIRED';
      error.oldest = oldest;
      throw error;
    }
    return this.items.filter(item => item.id > after).slice(0, Math.min(50, limit));
  }

  page(after) {
    const messages = this.list(after);
    return { messages, cursor: messages.at(-1)?.id ?? after };
  }

  compact() {
    const retained = this.items.slice(-this.maxEntries);
    this.rewrite(retained);
    this.items = retained;
    this.keys = new Set(this.items.map(item => item.waKey));
  }

  rewrite(items) {
    const temporary = `${this.path}.tmp`;
    writeFileSync(temporary, items.map(item => JSON.stringify(item)).join('\n') + '\n', { mode: 0o600 });
    renameSync(temporary, this.path);
  }
}

export const normalizePhone = value => String(value ?? '').replace(/[^0-9]/g, '');
export const ownerJid = phone => `${normalizePhone(phone)}@s.whatsapp.net`;

export function incomingText(message, phone, sentIds = new Set()) {
  const key = message?.key;
  const jid = key?.remoteJid;
  if (jid !== ownerJid(phone) || !key.id || sentIds.has(key.id)) return null;
  const content = message.message?.ephemeralMessage?.message ?? message.message;
  const mediaType = ['imageMessage', 'stickerMessage', 'videoMessage'].find(type => content?.[type]);
  const media = mediaType ? { type: mediaType, payload: content[mediaType] } : null;
  const body = content?.conversation ?? content?.extendedTextMessage?.text ??
    (media ? (media.payload.caption || '') : '');
  if (typeof body !== 'string' || (!body.trim() && !media)) return null;
  return { waKey: `${jid}:${key.id}`, from: jid, body: body.trim(), media, senderName: 'Owner', fromMe: !!key.fromMe };
}
