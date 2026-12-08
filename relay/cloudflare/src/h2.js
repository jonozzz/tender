// A minimal HTTP/2 client (RFC 9113, header compression RFC 7541) for one request per
// connection, over any socket with web streams (`readable`, `writable`).
//
// Workers' fetch() only speaks HTTP/1.1 to the internet, and APNs only HTTP/2. Workers can open
// a TLS socket (cloudflare:sockets), and APNs speaks HTTP/2 on it without ALPN ("prior
// knowledge"), so this is all the relay needs: one POST, one small answer.

const PREFACE = new TextEncoder().encode('PRI * HTTP/2.0\r\n\r\nSM\r\n\r\n');
const DATA = 0x0, HEADERS = 0x1, RST_STREAM = 0x3, SETTINGS = 0x4, PING = 0x6, GOAWAY = 0x7, CONTINUATION = 0x9;
const END_STREAM = 0x1, ACK = 0x1, END_HEADERS = 0x4, PADDED = 0x8, PRIORITY = 0x20;
const STREAM = 1;

function frame(type, flags, stream, payload = new Uint8Array(0)) {
  const f = new Uint8Array(9 + payload.length);
  f[0] = payload.length >> 16; f[1] = (payload.length >> 8) & 0xff; f[2] = payload.length & 0xff;
  f[3] = type; f[4] = flags;
  new DataView(f.buffer).setUint32(5, stream & 0x7fffffff);
  f.set(payload, 9);
  return f;
}

const concat = (...parts) => {
  const out = new Uint8Array(parts.reduce((n, p) => n + p.length, 0));
  let i = 0;
  for (const p of parts) { out.set(p, i); i += p.length; }
  return out;
};

// MARK: HPACK

// RFC 7541 Appendix A.
const STATIC = [null,
  [':authority', ''], [':method', 'GET'], [':method', 'POST'], [':path', '/'], [':path', '/index.html'],
  [':scheme', 'http'], [':scheme', 'https'], [':status', '200'], [':status', '204'], [':status', '206'],
  [':status', '304'], [':status', '400'], [':status', '404'], [':status', '500'], ['accept-charset', ''],
  ['accept-encoding', 'gzip, deflate'], ['accept-language', ''], ['accept-ranges', ''], ['accept', ''],
  ['access-control-allow-origin', ''], ['age', ''], ['allow', ''], ['authorization', ''], ['cache-control', ''],
  ['content-disposition', ''], ['content-encoding', ''], ['content-language', ''], ['content-length', ''],
  ['content-location', ''], ['content-range', ''], ['content-type', ''], ['cookie', ''], ['date', ''], ['etag', ''],
  ['expect', ''], ['expires', ''], ['from', ''], ['host', ''], ['if-match', ''], ['if-modified-since', ''],
  ['if-none-match', ''], ['if-range', ''], ['if-unmodified-since', ''], ['last-modified', ''], ['link', ''],
  ['location', ''], ['max-forwards', ''], ['proxy-authenticate', ''], ['proxy-authorization', ''], ['range', ''],
  ['referer', ''], ['refresh', ''], ['retry-after', ''], ['server', ''], ['set-cookie', ''],
  ['strict-transport-security', ''], ['transfer-encoding', ''], ['user-agent', ''], ['vary', ''], ['via', ''],
  ['www-authenticate', ''],
];

// RFC 7541 Appendix B: the length in bits of each symbol's code (0–255, then EOS). The code is
// canonical, so the codes follow from the lengths.
const HUFFMAN_LENGTHS = [
  13, 23, 28, 28, 28, 28, 28, 28, 28, 24, 30, 28, 28, 30, 28, 28, 28, 28, 28, 28, 28, 28, 30, 28, 28, 28, 28, 28, 28, 28, 28, 28,
  6, 10, 10, 12, 13, 6, 8, 11, 10, 10, 8, 11, 8, 6, 6, 6, 5, 5, 5, 6, 6, 6, 6, 6, 6, 6, 7, 8, 15, 6, 12, 10,
  13, 6, 7, 7, 7, 7, 7, 7, 7, 7, 7, 7, 7, 7, 7, 7, 7, 7, 7, 7, 7, 7, 7, 7, 8, 7, 8, 13, 19, 13, 14, 6,
  15, 5, 6, 5, 6, 5, 6, 6, 6, 5, 7, 7, 6, 6, 6, 5, 6, 7, 6, 5, 5, 6, 7, 7, 7, 7, 7, 15, 11, 14, 13, 28,
  20, 22, 20, 20, 22, 22, 22, 23, 22, 23, 23, 23, 23, 23, 24, 23, 24, 24, 22, 23, 24, 23, 23, 23, 23, 21, 22, 23, 22, 23, 23, 24,
  22, 21, 20, 22, 22, 23, 23, 21, 23, 22, 22, 24, 21, 22, 23, 23, 21, 21, 22, 21, 23, 22, 23, 23, 20, 22, 22, 22, 23, 22, 22, 23,
  26, 26, 20, 19, 22, 23, 22, 25, 26, 26, 26, 27, 27, 26, 24, 25, 19, 21, 26, 27, 27, 26, 27, 24, 21, 21, 26, 26, 28, 27, 27, 27,
  20, 24, 20, 21, 22, 21, 21, 23, 22, 22, 25, 25, 24, 24, 26, 23, 26, 27, 26, 26, 27, 27, 27, 27, 27, 28, 27, 27, 27, 27, 27, 26,
  30,
];

// A binary tree of the codes: a node is [zero, one]; a leaf is a symbol number.
const huffmanTree = (() => {
  const order = HUFFMAN_LENGTHS.map((len, sym) => [len, sym]).sort((a, b) => a[0] - b[0] || a[1] - b[1]);
  const root = [null, null];
  let code = 0, prev = order[0][0];
  order.forEach(([len, sym], i) => {
    if (i > 0) { code = (code + 1) * 2 ** (len - prev); prev = len; }
    let node = root;
    for (let bit = len - 1; bit > 0; bit--) {
      const b = Math.floor(code / 2 ** bit) % 2;
      node = node[b] ??= [null, null];
    }
    node[code % 2] = sym;
  });
  return root;
})();

function huffmanDecode(bytes) {
  let out = '', node = huffmanTree;
  for (const byte of bytes) {
    for (let bit = 7; bit >= 0; bit--) {
      const next = node[(byte >> bit) & 1];
      if (next === null) throw new Error('hpack: bad huffman code');
      if (typeof next === 'number') {
        if (next === 256) throw new Error('hpack: EOS in string');
        out += String.fromCharCode(next);
        node = huffmanTree;
      } else {
        node = next;
      }
    }
  }
  // What is left is padding: the start of EOS, all ones.
  return out;
}

function encodeInt(value, prefixBits, firstByte) {
  const max = (1 << prefixBits) - 1;
  if (value < max) return [firstByte | value];
  const out = [firstByte | max];
  value -= max;
  while (value >= 128) { out.push((value % 128) + 128); value = Math.floor(value / 128); }
  out.push(value);
  return out;
}

function encodeString(s) {
  const bytes = new TextEncoder().encode(s);
  return [...encodeInt(bytes.length, 7, 0), ...bytes];
}

// Every field as a literal without indexing (no state on either side), with the static
// table's name where it has one.
export function encodeHeaders(headers) {
  const out = [];
  for (const [name, value] of headers) {
    const index = STATIC.findIndex((e) => e && e[0] === name);
    if (index > 0 && index < 15) out.push(...encodeInt(index, 4, 0x00));
    else out.push(0x00, ...encodeString(name));
    out.push(...encodeString(String(value)));
  }
  return new Uint8Array(out);
}

export class HpackDecoder {
  constructor() { this.table = []; this.size = 0; this.maxSize = 4096; }

  entry(index) {
    if (index > 0 && index < STATIC.length) return STATIC[index];
    const e = this.table[index - STATIC.length];
    if (!e) throw new Error(`hpack: no entry ${index}`);
    return e;
  }

  add(name, value) {
    this.table.unshift([name, value]);
    this.size += name.length + value.length + 32;
    this.evict();
  }

  evict() {
    while (this.size > this.maxSize && this.table.length) {
      const [n, v] = this.table.pop();
      this.size -= n.length + v.length + 32;
    }
  }

  decode(block) {
    let i = 0;
    const int = (prefixBits) => {
      const max = (1 << prefixBits) - 1;
      let value = block[i++] & max;
      if (value < max) return value;
      let shift = 1;
      let b;
      do { b = block[i++]; value += (b & 127) * shift; shift *= 128; } while (b & 128);
      return value;
    };
    const string = () => {
      const huffman = (block[i] & 0x80) !== 0;
      const len = int(7);
      const bytes = block.subarray(i, i + len);
      if (bytes.length !== len) throw new Error('hpack: truncated string');
      i += len;
      return huffman ? huffmanDecode(bytes) : new TextDecoder().decode(bytes);
    };
    const fields = [];
    while (i < block.length) {
      const b = block[i];
      if (b & 0x80) {
        fields.push(this.entry(int(7)));
      } else if (b & 0x40) {
        const index = int(6);
        const name = index ? this.entry(index)[0] : string();
        const value = string();
        this.add(name, value);
        fields.push([name, value]);
      } else if (b & 0x20) {
        this.maxSize = int(5);
        this.evict();
      } else {
        const index = int(4);
        const name = index ? this.entry(index)[0] : string();
        fields.push([name, string()]);
      }
    }
    return fields;
  }
}

// MARK: Request

// One request on a fresh connection: { status, headers, body }. Throws on a protocol error,
// a reset stream or the timeout.
export async function request(socket, { method = 'POST', authority, path, headers = [], body, timeoutMs = 10000 }) {
  const writer = socket.writable.getWriter();
  const reader = socket.readable.getReader();
  const payload = typeof body === 'string' ? new TextEncoder().encode(body) : body;
  const block = encodeHeaders([[':method', method], [':scheme', 'https'], [':authority', authority], [':path', path], ...headers]);

  let timer;
  const timeout = new Promise((_, reject) => { timer = setTimeout(() => reject(new Error('timeout')), timeoutMs); });

  const exchange = (async () => {
    // Our settings: no server push. Then the request, in one write.
    await writer.write(concat(
      PREFACE,
      frame(SETTINGS, 0, 0, new Uint8Array([0, 2, 0, 0, 0, 0])),
      frame(HEADERS, END_HEADERS | (payload ? 0 : END_STREAM), STREAM, block),
      ...(payload ? [frame(DATA, END_STREAM, STREAM, payload)] : []),
    ));

    const hpack = new HpackDecoder();
    let buffer = new Uint8Array(0);
    let headerBlock = null; // HEADERS waiting for CONTINUATION
    let ended = false;
    const fields = [];
    const data = [];

    const handle = async (type, flags, stream, p) => {
      if (type === SETTINGS) {
        if (!(flags & ACK)) await writer.write(frame(SETTINGS, ACK, 0));
      } else if (type === PING) {
        if (!(flags & ACK)) await writer.write(frame(PING, ACK, 0, p));
      } else if (type === GOAWAY) {
        const last = new DataView(p.buffer, p.byteOffset).getUint32(0) & 0x7fffffff;
        if (last < STREAM) throw new Error(`goaway ${new DataView(p.buffer, p.byteOffset).getUint32(4)}`);
      } else if (stream !== STREAM) {
        // WINDOW_UPDATE, PRIORITY and the like: nothing to do for one small request.
      } else if (type === RST_STREAM) {
        throw new Error(`stream reset ${new DataView(p.buffer, p.byteOffset).getUint32(0)}`);
      } else if (type === HEADERS || type === CONTINUATION) {
        let fragment = p;
        if (type === HEADERS) {
          const pad = flags & PADDED ? p[0] : 0;
          fragment = p.subarray((flags & PADDED ? 1 : 0) + (flags & PRIORITY ? 5 : 0), p.length - pad);
          headerBlock = fragment;
        } else {
          headerBlock = concat(headerBlock ?? new Uint8Array(0), fragment);
        }
        if (flags & END_HEADERS) {
          fields.push(...hpack.decode(headerBlock));
          headerBlock = null;
        }
        if (type === HEADERS && flags & END_STREAM) ended = true;
      } else if (type === DATA) {
        const pad = flags & PADDED ? p[0] : 0;
        data.push(p.subarray(flags & PADDED ? 1 : 0, p.length - pad));
        if (flags & END_STREAM) ended = true;
      }
    };

    while (!ended || headerBlock) {
      while (buffer.length >= 9) {
        const len = (buffer[0] << 16) | (buffer[1] << 8) | buffer[2];
        if (buffer.length < 9 + len) break;
        const stream = new DataView(buffer.buffer, buffer.byteOffset).getUint32(5) & 0x7fffffff;
        await handle(buffer[3], buffer[4], stream, buffer.slice(9, 9 + len));
        buffer = buffer.subarray(9 + len);
        if (ended && !headerBlock) break;
      }
      if (ended && !headerBlock) break;
      const { value, done } = await reader.read();
      if (done) throw new Error('connection closed');
      buffer = concat(buffer, value);
    }

    // Informational answers (1xx) come before the final one; the last :status counts.
    const status = Number(fields.filter(([n]) => n === ':status').at(-1)?.[1]);
    return { status, headers: fields, body: concat(...data) };
  })();

  try {
    return await Promise.race([exchange, timeout]);
  } finally {
    clearTimeout(timer);
    // Close politely (GOAWAY, no error), then the socket; errors here do not matter any more,
    // and a peer that stopped reading must not keep us waiting.
    writer.write(frame(GOAWAY, 0, 0, new Uint8Array(8))).catch(() => {});
    try { writer.releaseLock(); reader.releaseLock(); } catch { /* pending read */ }
    try { await socket.close?.(); } catch { /* closed */ }
    exchange.catch(() => {}); // after a timeout
  }
}
