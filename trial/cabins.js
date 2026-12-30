// 비행기마다의 좌석 배치. 서버의 V17__cabins.sql과 같다.

const N = 'NEAR_DOOR', P = 'PLAIN', X = 'EXIT', W = 'WIDE';

/** 줄은 [첫 줄, 끝 줄, 자리 글자, 종류, 젖혀지지 않는 자리, 창이 없는 자리]다. */
const cabin = (code, aircraft, front, rear, ...rows) => [code, {
  code, aircraft, front, rear,
  rows: rows.map(([first, last, seats, kind, fixed = '', noWindow = '']) => ({ first, last, seats, kind, fixed, noWindow })),
  capacity: rows.reduce((sum, [first, last, seats]) => sum + (last - first + 1) * seats.replace(/[^A-F]/g, '').length, 0),
}];

const ALL = 'ABC DEF', PAIRS = 'AC DF';
export const CABINS = Object.fromEntries([
  cabin('738-189', '737-800', '타는 문, 화장실, 주방', '화장실, 주방', [1, 1, 'ABC ...', N], [2, 3, ALL, N], [4, 13, ALL, P], [14, 14, ALL, P, 'ABCDEF'], [15, 15, ALL, X, 'ABCDEF'], [16, 16, ALL, X], [17, 32, ALL, P]),
  cabin('738-174', '737-800', '타는 문, 화장실, 주방', '화장실, 주방', [1, 3, PAIRS, W], [6, 8, ALL, N], [9, 13, ALL, P], [14, 14, ALL, P, 'ABCDEF'], [15, 15, ALL, X, 'ABCDEF'], [16, 16, ALL, X], [17, 32, ALL, P]),
  cabin('32Q-194', 'A321neo', '타는 문, 화장실, 주방', '화장실, 주방', [1, 2, PAIRS, W], [5, 7, ALL, N], [8, 9, ALL, P], [10, 10, '.BC DE.', P, 'BCDE'], [11, 11, '... DEF', X], [12, 16, ALL, P],
    [17, 17, ALL, P, '', 'A'], [18, 22, ALL, P], [23, 23, 'ABC DE.', P, 'ABCDE'], [24, 24, '... DEF', X, '', 'F'], [25, 36, ALL, P], [37, 37, 'ABC ...', P]),
  cabin('AT7-70', 'ATR 72-600', '짐칸', '타는 문, 화장실', [1, 1, PAIRS, X], [2, 15, PAIRS, P], [16, 16, PAIRS, N], [17, 17, PAIRS, N, 'DF'], [18, 18, 'AC ..', N, 'AC']),
]);

/** 앞줄 왼쪽 창가부터의 자리. place는 일행이 얼마나 가까운지 잴 때 쓴다. 서버의 Cabin과 같다. */
export function seatsOf({ rows }) {
  let line = 0;   // 없는 줄 번호가 있어도 바로 앞뒤에 붙은 줄이라 번호로 재지 않는다
  return rows.flatMap(({ first, last, seats, kind }) => Array.from({ length: last - first + 1 }, (_, i) => first + i).flatMap(row => {
    const at = line++ * 10;
    return [...seats].flatMap((letter, i) => /[A-F]/.test(letter) ? [{ no: row + letter, kind, place: at + i }] : []);
  }));
}
