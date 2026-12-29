// 탑승권 글자를 QR 코드로 그린다. 탑승권은 늘 60자라서 여러 크기 가운데 하나(버전 3, 오류 복구 M)만 만든다.
// 숫자, 영어 대문자, 빈칸과 몇 가지 기호로 된 글을 61자까지 담는다.

const SIZE = 29;
const LETTERS = '0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:';
const [DATA, REPAIR] = [44, 26];   // 글을 담는 바이트와 오류를 고치는 바이트
const MASKS = [(x, y) => (x + y) % 2, (x, y) => y % 2, x => x % 3, (x, y) => (x + y) % 3, (x, y) => (Math.floor(x / 3) + Math.floor(y / 2)) % 2,
  (x, y) => x * y % 2 + x * y % 3, (x, y) => (x * y % 2 + x * y % 3) % 2, (x, y) => ((x + y) % 2 + x * y % 3) % 2];

/** 글자를 두 개씩 묶어 11비트로 적고, 남는 자리는 정해진 바이트로 채운다. */
function pack(text) {
  let bits = '0010' + text.length.toString(2).padStart(9, '0');
  for (let i = 0; i < text.length; i += 2) {
    const pair = [...text.slice(i, i + 2)].map(c => LETTERS.indexOf(c));
    if (text.length > 61 || pair.includes(-1)) throw new Error('이 QR 코드에 담을 수 없는 글입니다.');
    bits += pair.length === 2 ? (pair[0] * 45 + pair[1]).toString(2).padStart(11, '0') : pair[0].toString(2).padStart(6, '0');
  }
  bits = (bits + '0000').slice(0, DATA * 8);
  bits = bits.padEnd(Math.ceil(bits.length / 8) * 8, '0');
  const bytes = bits.match(/.{8}/g).map(b => parseInt(b, 2));
  for (let i = 0; bytes.length < DATA; i++) bytes.push(i % 2 ? 0x11 : 0xEC);
  return bytes;
}

/** 바이트의 곱셈. 256개짜리 유한체에서 한다. */
function times(a, b) {
  let product = 0;
  for (let i = 7; i >= 0; i--) product = (product << 1) ^ ((product >> 7) * 0x11D) ^ ((b >> i & 1) * a);
  return product;
}

/** 리드 솔로몬 부호. 일부가 가려지거나 비쳐도 읽히게 하는 바이트를 만든다. */
function repair(bytes) {
  let divisor = [1];
  for (let i = 0, root = 1; i < REPAIR; i++, root = times(root, 2)) {
    divisor = [...divisor, 0].map((d, j) => d ^ (j ? times(divisor[j - 1], root) : 0));
  }
  let rest = [...bytes, ...Array(REPAIR).fill(0)];
  for (let i = 0; i < bytes.length; i++) {
    const lead = rest[i];
    divisor.forEach((d, j) => rest[i + j] ^= times(d, lead));
  }
  return rest.slice(bytes.length);
}

/** 읽는 기계가 방향과 크기를 잡는 무늬. 글은 이 무늬를 피해 적는다. */
function frame() {
  const grid = Array.from({ length: SIZE }, () => Array(SIZE).fill(null));
  const square = (cx, cy, reach, dark) => {
    for (let y = -reach; y <= reach; y++) for (let x = -reach; x <= reach; x++) {
      if (grid[cy + y]?.[cx + x] !== undefined) grid[cy + y][cx + x] = dark(Math.max(Math.abs(x), Math.abs(y)));
    }
  };
  for (let i = 0; i < SIZE; i++) grid[6][i] = grid[i][6] = i % 2 === 0;
  for (const [x, y] of [[3, 3], [SIZE - 4, 3], [3, SIZE - 4]]) square(x, y, 4, d => d !== 2 && d !== 4);
  square(SIZE - 7, SIZE - 7, 2, d => d !== 1);
  return grid;
}

/** 어떤 가림 무늬를 썼는지를 두 군데에 적는다. */
function sign(grid, mask) {
  let rest = mask;
  for (let i = 0; i < 10; i++) rest = (rest << 1) ^ ((rest >> 9) * 0x537);
  const bits = (mask << 10 | rest) ^ 0x5412;
  for (let i = 0; i < 15; i++) {
    const dark = (bits >> i & 1) === 1;
    if (i < 8) grid[i < 6 ? i : i + 1][8] = grid[8][SIZE - 1 - i] = dark;
    else {
      grid[8][i === 8 ? 7 : 14 - i] = dark;
      grid[SIZE - 15 + i][8] = dark;
    }
  }
  grid[SIZE - 8][8] = true;
}

/** 오른쪽 아래에서부터 두 칸씩 오르내리며 적는다. */
function write(grid, bytes, mask) {
  let i = 0;
  for (let right = SIZE - 1; right > 0; right -= right === 8 ? 3 : 2) {
    const up = (right + 1 & 2) === 0;
    for (let step = 0; step < SIZE; step++) for (const x of [right, right - 1]) {
      const y = up ? SIZE - 1 - step : step;
      if (grid[y][x] === null) {
        grid[y][x] = (bytes[i >> 3] >> (7 - i % 8) & 1) === 1 !== (MASKS[mask](x, y) === 0);
        i++;
      }
    }
  }
}

/** 한 색이 길게 이어지거나 방향을 잡는 무늬와 닮은 곳이 많을수록 읽기 어렵다. */
function hardness(grid) {
  const lines = [...grid, ...grid.map((_, x) => grid.map(row => row[x]))].map(line => line.map(Number).join(''));
  let score = 0;
  for (const line of lines) {
    for (const [run] of line.matchAll(/0{5,}|1{5,}/g)) score += run.length - 2;
    score += 40 * [...line.matchAll(/(?=10111010000|00001011101)/g)].length;
  }
  for (let y = 1; y < SIZE; y++) for (let x = 1; x < SIZE; x++) {
    if (grid[y][x] === grid[y - 1][x] && grid[y][x] === grid[y][x - 1] && grid[y][x] === grid[y - 1][x - 1]) score += 3;
  }
  const dark = grid.flat().filter(Boolean).length / SIZE ** 2;
  return score + 10 * Math.floor(Math.abs(dark - 0.5) * 20);
}

/** 칸마다 검은지를 담은 29x29 표. */
export function qr(text) {
  const data = pack(text);
  const bytes = [...data, ...repair(data), 0];
  return MASKS.map((_, mask) => {
    const grid = frame();
    sign(grid, mask);
    write(grid, bytes, mask);
    return grid;
  }).reduce((best, grid) => hardness(grid) < hardness(best) ? grid : best);
}

/** 화면에 그릴 그림. 둘레의 흰 자리도 규격이 정한 것이다. */
export function qrImage(text, label) {
  const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  svg.setAttribute('viewBox', `-4 -4 ${SIZE + 8} ${SIZE + 8}`);
  svg.setAttribute('role', 'img');
  svg.setAttribute('aria-label', label);
  svg.setAttribute('shape-rendering', 'crispEdges');
  const path = document.createElementNS('http://www.w3.org/2000/svg', 'path');
  path.setAttribute('d', qr(text).flatMap((row, y) => row.map((dark, x) => dark ? `M${x} ${y}h1v1h-1z` : '')).join(''));
  svg.append(path);
  return svg;
}
