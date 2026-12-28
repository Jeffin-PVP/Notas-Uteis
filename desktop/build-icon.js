const fs = require('node:fs');
const path = require('node:path');
const zlib = require('node:zlib');

const size = 256;
const shapes = [
  { color: [18, 13, 48, 255], points: [[0, 0], [48, 0], [48, 48], [0, 48]] },
  { color: [168, 85, 247, 255], points: [[12, 7], [32, 7], [38, 13], [38, 40], [12, 40]] },
  { color: [34, 26, 85, 255], points: [[10, 9], [30, 9], [36, 15], [36, 41], [10, 41]] },
  { color: [236, 233, 255, 255], points: [[15, 17], [31, 17], [31, 19], [15, 19]] },
  { color: [236, 233, 255, 255], points: [[15, 23], [31, 23], [31, 25], [15, 25]] },
  { color: [236, 233, 255, 255], points: [[15, 29], [26, 29], [26, 31], [15, 31]] },
  { color: [34, 211, 238, 255], points: [[30, 9], [30, 16], [37, 16]] }
];

function contains(points, x, y) {
  let inside = false;
  for (let i = 0, j = points.length - 1; i < points.length; j = i++) {
    const [xi, yi] = points[i];
    const [xj, yj] = points[j];
    if ((yi > y) !== (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside;
  }
  return inside;
}

function crc32(buffer) {
  let crc = 0xffffffff;
  for (const byte of buffer) {
    crc ^= byte;
    for (let bit = 0; bit < 8; bit++) crc = (crc >>> 1) ^ (crc & 1 ? 0xedb88320 : 0);
  }
  return (crc ^ 0xffffffff) >>> 0;
}

function chunk(name, data) {
  const type = Buffer.from(name);
  const length = Buffer.alloc(4);
  length.writeUInt32BE(data.length);
  const checksum = Buffer.alloc(4);
  checksum.writeUInt32BE(crc32(Buffer.concat([type, data])));
  return Buffer.concat([length, type, data, checksum]);
}

const raw = Buffer.alloc(size * (size * 4 + 1));
for (let y = 0; y < size; y++) {
  const row = y * (size * 4 + 1);
  raw[row] = 0;
  for (let x = 0; x < size; x++) {
    let color = shapes[0].color;
    const vx = (x + 0.5) * 48 / size, vy = (y + 0.5) * 48 / size;
    for (const shape of shapes) if (contains(shape.points, vx, vy)) color = shape.color;
    const offset = row + 1 + x * 4;
    raw.set(color, offset);
  }
}

const header = Buffer.alloc(13);
header.writeUInt32BE(size, 0);
header.writeUInt32BE(size, 4);
header[8] = 8;
header[9] = 6;
const png = Buffer.concat([
  Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]),
  chunk('IHDR', header),
  chunk('IDAT', zlib.deflateSync(raw)),
  chunk('IEND', Buffer.alloc(0))
]);
const iconHeader = Buffer.alloc(22);
iconHeader.writeUInt16LE(1, 2);
iconHeader.writeUInt16LE(1, 4);
iconHeader[6] = 0;
iconHeader[7] = 0;
iconHeader.writeUInt16LE(1, 10);
iconHeader.writeUInt16LE(32, 12);
iconHeader.writeUInt32LE(png.length, 14);
iconHeader.writeUInt32LE(iconHeader.length, 18);

fs.writeFileSync(path.join(__dirname, 'icon.ico'), Buffer.concat([iconHeader, png]));
