import { api, fees, fill, find, header, left, make, unseen, won } from './common.js';

header();

/** 하루는 1일보다 24시간이 헷갈리지 않는다. */
const time = minutes => minutes === 1440 ? '24시간' : left(minutes * 60);
const names = list => list.map(s => s.name).join(', ');
const link = (path, name) => make('a', { href: path }, name);

const rule = (id, title, ...body) => make('section', { class: 'rule', id }, make('h2', {}, title), make('div', {}, body.map(b => typeof b === 'string' || Array.isArray(b) ? make('p', {}, b) : b)));

/** 운임을 옆으로 늘어놓아 한 가지 조건을 견주어 볼 수 있게 한다. */
function fares(products) {
  const row = (name, of) => make('tr', {}, make('th', { scope: 'row' }, name), products.map(of));
  const cell = of => p => make('td', {}, of(p));
  return make('div', { class: 'scroll' }, make('table', { class: 'compare' },
    make('thead', {}, make('tr', {}, make('th', {}, unseen('조건')), products.map(p => make('th', { scope: 'col' }, p.name)))),
    make('tbody', {}, row('예약하고 결제할 때까지', cell(p => time(p.payWithinMinutes))), row('어린이 운임', cell(p => p.childPercent === 100 ? '어른과 같음' : `어른의 ${p.childPercent}%`)),
      row('무료 위탁 수하물', cell(p => p.bagKg ? `${p.bagKg}kg` : '없음')),
      row('환불 수수료', p => fees(p.refund)), row('변경 수수료', p => fees(p.change)))));
}

async function load() {
  const [g, { products, surcharges }] = await Promise.all([api('GET', '/guide'), api('GET', '/fare-rules')]);
  const back = surcharges.filter(s => s.refundable), kept = surcharges.filter(s => !s.refundable);
  fill(find('#guide'),
    rule('fares', '운임', `같은 비행기라도 운임마다 값과 조건이 다릅니다. 수수료는 한 사람의 한 구간마다 받습니다. 변경할 때는 새 운임과의 차액을 함께 냅니다.`,
      fares(products),
      `운임에 더해 ${surcharges.map(s => `${s.name} ${won(s.adult)}`).join(', ')}을 한 구간마다 받습니다. 화면에 보이는 값은 모두 이 금액을 더한 값입니다.`),
    rule('booking', '예약과 결제', `한 번에 ${g.maxSeats}석까지, 비행기가 떠나기 ${time(g.salesCloseMinutes)} 전까지 예약합니다. 안고 타는 유아는 좌석에 넣지 않습니다.`,
      `정한 시간 안에 결제하지 않으면 예약은 저절로 취소됩니다. ${g.groupFrom}명부터는 바로 취소하지 않고 직원이 먼저 연락합니다.`),
    rule('waiting', '좌석이 없을 때', `매진된 편에는 대기를 신청할 수 있습니다. 좌석이 돌아오면 먼저 신청한 순서로 자리를 드리고, 그때부터 ${time(g.waitlistPayMinutes)} 안에 결제하면 됩니다. 출발 ${time(g.waitlistCloseMinutes)} 전까지 자리가 나지 않으면 대기가 끝납니다.`),
    rule('children', '어린이와 유아', `타는 날에 ${g.infantBelow}세가 되지 않았으면 유아, ${g.childBelow}세가 되지 않았으면 어린이입니다. 왕복이면 두 편 모두 타는 날의 나이가 맞아야 합니다.`,
      '유아는 어른 한 명이 한 명만 안고 타고, 값을 받지 않습니다. 유아도 항공권은 한 장이 나옵니다. 어린이만 따로 예약할 수는 없습니다.'),
    rule('bags', '수하물', `기내에는 누구나 ${g.bag.cabinKg}kg까지 가지고 탑니다. 무료로 맡기는 무게는 운임마다 다르고, 위의 표에 있습니다.`,
      ['더 맡기려면 항공권을 산 뒤 ', link('trip.html', '내 예약'), `에서 ${g.bag.stepKg}kg마다 ${won(g.bag.stepPrice)}에 삽니다. 한 사람이 한 구간에 ${g.bag.mostKg}kg까지 더할 수 있습니다.`]),
    rule('seats', '자리 미리 고르기', `자리는 탑승 수속을 할 때 무료로 고릅니다. 그 전에 정해 두려면 내 예약에서 미리 삽니다. 넓은 자리는 ${won(g.seat.WIDE)}, 비상구 옆은 ${won(g.seat.EXIT)}, 타는 문에서 가까운 자리는 ${won(g.seat.NEAR_DOOR)}, 나머지는 ${won(g.seat.PLAIN)}입니다.`,
      ['비행기마다 자리가 다릅니다. 어느 편이 무슨 비행기인지, 넓은 자리와 비상구가 어디인지는 ', link('planes.html', '비행기와 좌석'), '에서 볼 수 있습니다.'],
      `수하물과 자리는 출발 ${time(g.checkInOpensMinutes)} 전까지 사고, 그때까지는 하나씩 취소할 수 있습니다. 항공권을 환불하면 이 값은 언제나 모두 돌려드립니다. 편을 바꾸면 수하물은 새 편으로 옮겨 가고, 자리 값은 돌려드립니다.`),
    rule('check-in', '탑승 수속', [`출발 ${time(g.checkInOpensMinutes)} 전부터 `, time(g.checkInClosesMinutes), ' 전까지 ', link('trip.html', '내 예약'), '에서 자리를 고르고 탑승권을 받습니다. 자리를 고르지 않으면 일행끼리 가까운 자리를 드립니다.'],
      `비상구 옆에는 유아를 안지 않은 ${g.exitRowAge}세 이상만 앉습니다. 비상시에 승무원을 도와야 하기 때문입니다.`),
    rule('refund', '바꾸기와 환불', '항공권을 산 날에는 무효로 하고 낸 돈을 모두 돌려받을 수 있습니다. 다음 날부터는 위의 운임 조건을 따릅니다.',
      `타지 않은 편의 ${names(back)}는 특가라도 돌려드립니다. ${names(kept)}는 돌려드리지 않습니다. 돈은 결제한 카드로 돌아갑니다.`),
    rule('delay', '늦어지거나 결항되면', [`결항되거나 ${time(g.toldDelayMinutes)} 이상 늦어지면 문자로 알립니다. 지금 상황은 `, link('status.html', '운항 조회'), '에서 볼 수 있습니다.'],
      `${time(g.waivedDelayMinutes)} 이상 늦어지면 앞뒤 ${g.waivedDays}일 안의 편으로 한 번 수수료 없이 바꾸거나, 낸 돈을 모두 돌려받을 수 있습니다.`,
      '결항되면 하루 안에 뜨는 다른 편의 빈자리로 먼저 옮겨 드립니다. 옮긴 편이 맞지 않으면 바꾸거나 환불받으면 됩니다.'),
    rule('about', '이 사이트', 'ZX항공은 예약 시스템을 공부하려고 지어낸 항공사입니다. 항공권으로 비행기를 탈 수 없고, 카드 결제와 문자도 실제로 나가지 않습니다.',
      ['여기에 없는 것은 ', link('air.html', 'AIR에게 물어보면'), ' 규칙을 찾아 근거와 함께 답합니다.']));
  // 규칙이 열 가지라 위에서 바로 골라 내려가게 한다
  fill(find('#topics'), [...document.querySelectorAll('.rule')].map(rule => make('a', { class: 'chip', href: `#${rule.id}` }, find('h2', rule).textContent)));
  if (location.hash) find(location.hash)?.scrollIntoView();
}

load().catch(error => fill(find('#guide'), make('p', { class: 'error' }, error.message)));
