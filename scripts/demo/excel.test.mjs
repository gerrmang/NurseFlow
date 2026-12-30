import assert from 'node:assert/strict';
import test from 'node:test';
import { deflateRawSync } from 'node:zlib';
import { readPeople, splitLongRuns } from './excel-plan.mjs';
import { readWorkbook } from './xlsx.mjs';

/** A minimal .xlsx: deflated zip entries (checksums are not read) and a central directory. */
function zip(files) {
  const locals = [], central = [];
  let offset = 0;
  for (const [name, text] of Object.entries(files)) {
    const data = deflateRawSync(Buffer.from(text));
    const local = Buffer.alloc(30);
    local.writeUInt32LE(0x04034b50, 0); local.writeUInt16LE(name.length, 26);
    const entry = Buffer.alloc(46);
    entry.writeUInt32LE(0x02014b50, 0); entry.writeUInt16LE(8, 10); entry.writeUInt32LE(data.length, 20);
    entry.writeUInt16LE(name.length, 28); entry.writeUInt32LE(offset, 42);
    locals.push(local, Buffer.from(name), data); central.push(entry, Buffer.from(name));
    offset += 30 + name.length + data.length;
  }
  const end = Buffer.alloc(22);
  end.writeUInt32LE(0x06054b50, 0); end.writeUInt16LE(Object.keys(files).length, 10); end.writeUInt32LE(offset, 16);
  return Buffer.concat([...locals, ...central, end]);
}

/** Reader over rows of strings, 1-based like a sheet. */
const sheet = rows => (row, column) => rows[row - 1]?.[column - 1] ?? null;
const header = [['', '성 명', '전월', ...Array.from({ length: 31 }, (_, i) => String(i + 1))], []];
const month = (codes = {}) => Array.from({ length: 31 }, (_, i) => codes[i + 1] ?? null);

test('엑셀의 공유 문자열·특수 문자·빈칸을 읽고 수식은 비운다', () => {
  const read = readWorkbook(zip({
    'xl/workbook.xml': '<workbook><sheets><sheet name="1월 &amp; 표" sheetId="1" r:id="rId1"/></sheets></workbook>',
    'xl/_rels/workbook.xml.rels': '<Relationships><Relationship Id="rId1" Target="worksheets/sheet1.xml"/></Relationships>',
    'xl/sharedStrings.xml': '<sst><si><t>가상</t><rPh><t>발음</t></rPh></si><si><r><t>N</t></r><r><t xml:space="preserve"> </t></r></si></sst>',
    'xl/worksheets/sheet1.xml': '<sheetData><row><c r="A1" t="s"><v>0</v></c><c r="B1" s="3"/><c r="AA1" t="s"><v>1</v></c><c r="C1"><f>1+1</f><v>2</v></c><c r="D1"><v>7</v></c></row></sheetData>',
  }));
  const cell = read('1월 & 표');
  assert.deepEqual([cell(1, 1), cell(1, 2), cell(1, 27), cell(1, 3), cell(1, 4)], ['가상', null, 'N', null, '7']);
  assert.throws(() => read('없는 시트'), /시트가 없습니다/);
});

test('A팀 위 줄은 빼고 팀·사번 없는 이름·전달 마지막 주를 읽는다', () => {
  const now = [...header, ['계장', '가상일(1)', '', ...month()], ['A(2)', '가상이(1234)', '', ...month({ 3: 'n', 4: 'OF' })],
    ['', '가상삼(5)', '', ...month()], ['N', '가상사', '', ...month({ 1: 'N' })]];
  const before = [...header, ['A(1)', '가상이(1234)', '', ...month({ 30: 'ET', 31: 'VY' })]];
  const people = readPeople(sheet(now), sheet(before), '2027-01');
  assert.deepEqual(people.map(p => [p.team, p.name]), [['A', '가상이'], ['A', '가상삼'], ['N', '가상사']]);
  assert.deepEqual(people[0].days.slice(0, 5), [null, null, 'N', 'OF', null]);
  assert.deepEqual(people[0].tail, ['OF', 'OF', 'OF', 'OF', 'OF', 'E', 'VY']);
  now[3][3] = '??';
  assert.throws(() => readPeople(sheet(now), sheet(before), '2027-01'), /알 수 없는 근무 코드/);
});

test('전달 근무와 미리 넣은 나이트 사이 빈 날에만 OF를 넣는다', () => {
  const tail = ['OF', 'OF', 'OF', 'OF', 'D', 'D', 'D'];
  const long = { name: '가상이', tail, days: month({ 4: 'N', 5: 'N', 6: 'N', 7: 'OF' }) };
  const fine = { name: '가상삼', tail, days: month({ 4: 'N', 5: 'N', 6: 'OF' }) };
  assert.deepEqual(splitLongRuns([long, fine], 5), [['가상이', 1]]);
  assert.equal(long.days[0], 'OF');
  assert.throws(() => splitLongRuns([{ name: '가상사', tail, days: month({ 1: 'N', 2: 'N', 3: 'N' }) }], 5), /연속 5일을 넘는/);
});
