import { inflateRawSync } from 'node:zlib';
import { DemoError } from './api.mjs';

/** Reads the entries of a .xlsx (zip) buffer. Only stored and deflated entries, which is all Excel writes. */
function unzip(buffer) {
  let end = buffer.length - 22;
  while (end >= 0 && buffer.readUInt32LE(end) !== 0x06054b50) end--;
  if (end < 0) throw new DemoError('엑셀(.xlsx) 파일이 아닙니다.');
  const files = new Map();
  let at = buffer.readUInt32LE(end + 16);
  for (let i = buffer.readUInt16LE(end + 10); i > 0; i--) {
    const method = buffer.readUInt16LE(at + 10);
    const size = buffer.readUInt32LE(at + 20);
    const nameLength = buffer.readUInt16LE(at + 28);
    const local = buffer.readUInt32LE(at + 42);
    const start = local + 30 + buffer.readUInt16LE(local + 26) + buffer.readUInt16LE(local + 28);
    const name = buffer.toString('utf8', at + 46, at + 46 + nameLength);
    files.set(name, () => {
      const data = buffer.subarray(start, start + size);
      return (method === 8 ? inflateRawSync(data) : data).toString('utf8');
    });
    at += 46 + nameLength + buffer.readUInt16LE(at + 30) + buffer.readUInt16LE(at + 32);
  }
  return name => {
    const read = files.get(name);
    if (!read) throw new DemoError('엑셀 파일 구조를 읽지 못했습니다.');
    return read();
  };
}

const named = { lt: '<', gt: '>', quot: '"', apos: "'", amp: '&' };
const unescape = s => s.replace(/&(#x[0-9a-f]+|#\d+|\w+);/gi, (all, e) => e[0] !== '#' ? named[e] ?? all
  : String.fromCodePoint(e[1].toLowerCase() === 'x' ? parseInt(e.slice(2), 16) : Number(e.slice(1))));
const texts = xml => [...xml.replace(/<rPh[\s\S]*?<\/rPh>/g, '').matchAll(/<t(?:\s[^>]*)?>([\s\S]*?)<\/t>/g)].map(m => unescape(m[1])).join('');
const attribute = (tag, name) => tag.match(new RegExp(`\\s${name}="([^"]*)"`))?.[1];

/** "AB12" → [12, 28]. */
function position(ref) {
  const [, letters, row] = ref.match(/^([A-Z]+)(\d+)$/);
  return [Number(row), [...letters].reduce((n, c) => n * 26 + c.charCodeAt(0) - 64, 0)];
}

/** Returns name → cell(row, column) reader with 1-based positions; formulas and blanks read as null. */
export function readWorkbook(buffer) {
  const file = unzip(buffer);
  const targets = new Map([...file('xl/_rels/workbook.xml.rels').matchAll(/<Relationship\s[^>]*>/g)]
    .map(([tag]) => [attribute(tag, 'Id'), attribute(tag, 'Target')]));
  let shared;
  try { shared = [...file('xl/sharedStrings.xml').matchAll(/<si>([\s\S]*?)<\/si>/g)].map(m => texts(m[1])); } catch { shared = []; }
  const sheets = new Map([...file('xl/workbook.xml').matchAll(/<sheet\s[^>]*>/g)]
    .map(([tag]) => [unescape(attribute(tag, 'name')), targets.get(attribute(tag, 'r:id'))]));
  return name => {
    const target = sheets.get(name);
    if (!target) throw new DemoError(`엑셀에 '${name}' 시트가 없습니다.`);
    const cells = new Map();
    const xml = file(target.startsWith('/') ? target.slice(1) : `xl/${target}`);
    for (const [, tag, body = ''] of xml.matchAll(/<c(\s[^>]*?)(?:\/>|>([\s\S]*?)<\/c>)/g)) {
      if (body.includes('<f')) continue;
      const raw = body.match(/<v>([\s\S]*?)<\/v>/)?.[1];
      const type = attribute(tag, 't');
      const value = type === 's' ? shared[Number(raw)] : type === 'inlineStr' ? texts(body) : raw === undefined ? null : unescape(raw);
      if (value?.trim()) cells.set(position(attribute(tag, 'r')).join(':'), value.trim());
    }
    return (row, column) => cells.get(`${row}:${column}`) ?? null;
  };
}
