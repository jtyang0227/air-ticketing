// 시각은 모두 한국 시각을 적은 글자(2026-12-30T09:05:00)로 다룬다. 글자의 순서가 곧 시간의 순서라 그대로 견줄 수 있다.

const KST = 9 * 3600000;
const DAY = 86400000;

export const iso = ms => new Date(ms + KST).toISOString().slice(0, 19);
export const ms = time => Date.parse(time + 'Z') - KST;
export const plus = (time, minutes) => iso(ms(time) + minutes * 60000);
export const earlier = (a, b) => a < b ? a : b;

export const dayOf = time => time.slice(0, 10);
export const addDays = (day, days) => new Date(Date.parse(day) + days * DAY).toISOString().slice(0, 10);
export const daysBetween = (from, to) => (Date.parse(to) - Date.parse(from)) / DAY;
export const dayNumber = day => Date.parse(day) / DAY;
export const dayFrom = number => new Date(number * DAY).toISOString().slice(0, 10);

/** 1월 6일 09:05 */
export const words = time => `${Number(time.slice(5, 7))}월 ${Number(time.slice(8, 10))}일 ${time.slice(11, 16)}`;
export const comma = amount => amount.toLocaleString('ko-KR');
