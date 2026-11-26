// Turns the pixel-art grids Shard AI draws into real PNG files.
// Encoder is synchronous and dependency-free (deflate "stored" blocks), which
// is plenty for 16x16 Minecraft textures.

import { crc32 } from './zip.js';

function adler32(bytes) {
  let a = 1;
  let b = 0;
  for (let i = 0; i < bytes.length; i++) {
    a = (a + bytes[i]) % 65521;
    b = (b + a) % 65521;
  }
  return ((b << 16) | a) >>> 0;
}

function chunk(type, data) {
  const out = new Uint8Array(12 + data.length);
  const view = new DataView(out.buffer);
  view.setUint32(0, data.length);
  for (let i = 0; i < 4; i++) out[4 + i] = type.charCodeAt(i);
  out.set(data, 8);
  view.setUint32(8 + data.length, crc32(out.subarray(4, 8 + data.length)));
  return out;
}

/** Encode RGBA pixels (width*height*4 bytes) as a PNG file. */
export function encodePng(width, height, rgba) {
  const stride = width * 4;
  const raw = new Uint8Array((stride + 1) * height);
  for (let y = 0; y < height; y++) {
    raw[y * (stride + 1)] = 0; // filter: none
    raw.set(rgba.subarray(y * stride, (y + 1) * stride), y * (stride + 1) + 1);
  }

  const blocks = Math.max(1, Math.ceil(raw.length / 65535));
  const zlib = new Uint8Array(2 + raw.length + blocks * 5 + 4);
  zlib[0] = 0x78;
  zlib[1] = 0x01;
  let pos = 2;
  for (let i = 0; i < blocks; i++) {
    const part = raw.subarray(i * 65535, Math.min(raw.length, (i + 1) * 65535));
    zlib[pos++] = i === blocks - 1 ? 1 : 0;
    zlib[pos++] = part.length & 0xff;
    zlib[pos++] = part.length >>> 8;
    zlib[pos++] = ~part.length & 0xff;
    zlib[pos++] = (~part.length >>> 8) & 0xff;
    zlib.set(part, pos);
    pos += part.length;
  }
  new DataView(zlib.buffer).setUint32(pos, adler32(raw));

  const header = new Uint8Array(13);
  const hv = new DataView(header.buffer);
  hv.setUint32(0, width);
  hv.setUint32(4, height);
  header[8] = 8; // bit depth
  header[9] = 6; // RGBA
  const signature = Uint8Array.of(0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a);
  const parts = [signature, chunk('IHDR', header), chunk('IDAT', zlib), chunk('IEND', new Uint8Array(0))];
  const out = new Uint8Array(parts.reduce((n, p) => n + p.length, 0));
  let offset = 0;
  for (const p of parts) {
    out.set(p, offset);
    offset += p.length;
  }
  return out;
}

function parseColor(text) {
  const value = text.trim().toLowerCase();
  if (value === 'transparent' || value === 'none' || value === 'clear') return [0, 0, 0, 0];
  let hex = value.replace(/^#/, '');
  if (/^[0-9a-f]{3}$/.test(hex)) hex = hex.replace(/./g, '$&$&');
  if (/^[0-9a-f]{6}$/.test(hex)) hex += 'ff';
  if (!/^[0-9a-f]{8}$/.test(hex)) return null;
  return [0, 2, 4, 6].map((i) => parseInt(hex.slice(i, i + 2), 16));
}

/**
 * Parse a texture drawn as text:
 *
 *   . = transparent
 *   a = #7a0a1e
 *   ---
 *   ................   (one row per line, one character per pixel)
 *
 * Returns {width, height, rgba, warnings}. Sloppy grids are repaired rather
 * than rejected: a missing texture is worse in-game than a slightly-off one.
 */
export function parseTexture(source) {
  const warnings = [];
  const palette = new Map();
  const rows = [];
  let inRows = false;

  for (const rawLine of source.split('\n')) {
    const line = rawLine.replace(/\r$/, '');
    if (!inRows) {
      if (/^\s*-{3,}\s*$/.test(line)) {
        inRows = true;
        continue;
      }
      const match = /^\s*(\S)\s*=\s*(.+?)\s*$/.exec(line);
      if (match) {
        const color = parseColor(match[2]);
        if (color) palette.set(match[1], color);
        else warnings.push(`unknown color "${match[2]}" for "${match[1]}"`);
      }
      continue;
    }
    if (line.trim() === '' || /^\s*```/.test(line)) continue;
    rows.push(line.trimEnd());
  }

  if (rows.length === 0) return null;

  const widest = rows.reduce((n, r) => Math.max(n, [...r].length), 0);
  let size = 16;
  for (const candidate of [16, 32, 64]) {
    if (Math.max(widest, rows.length) > candidate) continue;
    size = candidate;
    break;
  }
  if (Math.max(widest, rows.length) > 64) size = 64;
  if (widest !== size || rows.length !== size) {
    warnings.push(`grid was ${widest}x${rows.length}, fitted to ${size}x${size}`);
  }

  const rgba = new Uint8Array(size * size * 4);
  const unknown = new Set();
  for (let y = 0; y < size; y++) {
    const cells = [...(rows[y] ?? '')];
    for (let x = 0; x < size; x++) {
      const key = cells[x];
      if (key === undefined) continue;
      const color = palette.get(key);
      if (!color) {
        if (key !== ' ') unknown.add(key);
        continue;
      }
      rgba.set(color, (y * size + x) * 4);
    }
  }
  if (unknown.size) warnings.push(`pixels using undefined palette keys: ${[...unknown].join(' ')}`);

  return { width: size, height: size, rgba, warnings };
}

/** Text grid -> PNG bytes, or null when no pixels could be read. */
export function textureToPng(source) {
  const texture = parseTexture(source);
  if (!texture) return null;
  return { png: encodePng(texture.width, texture.height, texture.rgba), warnings: texture.warnings };
}
