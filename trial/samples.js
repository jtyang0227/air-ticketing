// 처음 열었을 때 올려 두는 특가와 공지. 진짜 서버의 SampleSale과 SampleNews다.
import { candidates, openSale } from './desk.js';
import { adultTotal } from './fares.js';
import * as news from './news.js';
import { s, today } from './state.js';
import { addDays, comma, words } from './time.js';

const [SEATS, AMOUNT, ADMIT] = [20, 19900, 10];

export function seed() {
  if (s.seeded) return;
  s.seeded = true;
  news.start();
  const [opensAt, closesAt] = [`${addDays(today(), 3)}T10:00:00`, `${addDays(today(), 5)}T22:00:00`];
  const flights = candidates({ origin: 'GMP', destination: 'CJU', from: addDays(today(), 15), to: addDays(today(), 17) }).filter(f => ['ZX101', 'ZX109'].includes(f.flightNo) && f.left >= SEATS);
  openSale({ name: '제주 특가', opensAt, closesAt, admitLimit: ADMIT, seats: SEATS, amount: AMOUNT, flightIds: flights.map(f => f.flightId) });
  news.add({ kind: 'SALE', title: `김포에서 제주까지 ${comma(adultTotal(AMOUNT))}원, ${words(opensAt)}에 엽니다`, startsAt: `${today()}T00:00:00`, endsAt: closesAt, pinned: true,
    body: `아침 7시 10분과 저녁 6시 40분에 김포를 떠나는 편을 한 편에 ${SEATS}석씩 팝니다. 운임 ${comma(AMOUNT)}원에 세금과 수수료를 더한 어른 한 명의 편도 값입니다.

여는 시각부터 줄을 서실 수 있고, 먼저 오신 순서로 한 번에 ${ADMIT}명씩 들어가 예약합니다. 기다리는 동안 앞에 몇 명이 있는지 보여 드리고, 모두 팔리면 바로 알려 드립니다.` });
}
