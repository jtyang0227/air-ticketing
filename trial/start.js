// 서버 없이 화면을 여는 체험판. 화면의 코드는 그대로 두고, 화면이 서버에 보내는 요청만 브라우저 안의 흉내 서버(server.js)로 돌린다.
// 화면의 코드보다 먼저 불려야 한다. 그 한 줄은 build.mjs가 넣는다.
import { CODE } from '../common.js';
import { notes } from './air.js';
import { ANSWERS } from './answers.js';
import { NOTES } from './notes.js';
import { answer } from './server.js';
import { startOver } from './state.js';

notes.push(...NOTES);

const network = window.fetch;
window.fetch = async (url, options = {}) => {
  if (!String(url).startsWith('/api/')) return network(url, options);
  await new Promise(done => setTimeout(done, String(url).endsWith('/messages') ? 700 : 60));   // 서버를 다녀오는 만큼 기다린다
  const said = options.body instanceof URLSearchParams ? Object.fromEntries(options.body) : options.body && JSON.parse(options.body);
  const { status, body } = answer(options.method, url.slice('/api'.length), { headers: options.headers, body: said });
  return new Response(body === undefined ? null : JSON.stringify(body), { status });
};

// ---------- 화면에 덧붙이는 말 ----------

const make = (tag, values, ...children) => {
  const node = Object.assign(document.createElement(tag), values);
  node.append(...children);
  return node;
};

function again() {
  startOver();
  Object.keys(sessionStorage).filter(key => key === 'booking' || key.startsWith('line-')).forEach(key => sessionStorage.removeItem(key));
  location.href = 'index.html';
}

function notice() {
  const line = document.querySelector('.notice p');
  line.firstChild.after('브라우저 안에서만 도는 체험판이라 적은 내용은 밖으로 나가지 않습니다. ');
  line.append(' ', make('a', { href: CODE }, '서버 코드 보기'), ' ', make('button', { type: 'button', className: 'link', onclick: again }, '처음부터 다시'));
}

/** 체험판의 AIR는 AI를 부르지 않으므로, 무엇을 물을 수 있는지 먼저 보여 준다. */
function questions() {
  const form = document.querySelector('#ask'), text = document.querySelector('#text');
  const ask = question => make('li', { style: 'padding: 4px 0; break-inside: avoid' }, make('button', { type: 'button', className: 'link', onclick: () => { text.value = question; form.requestSubmit(); } }, question));
  form.after(make('div', { className: 'soft small', style: 'margin-top: 28px' },
    make('p', {}, '체험판의 AIR는 AI를 부르지 않습니다. 규칙을 묻는 말에는 진짜 AIR가 했던 답을 받아 둔 것으로, 값과 환불에는 이 브라우저의 예약을 셈해 답합니다. 모르는 질문은 직원 화면에 적어 둡니다.'),
    make('details', { className: 'evidence' }, make('summary', {}, '물어볼 수 있는 규칙 모두 보기'), make('ul', { style: 'margin-top: 12px; columns: 2 280px' }, ...ANSWERS.map(({ asks: [question] }) => ask(question))))));
}

/** 브라우저 안에는 잴 서버가 없다. */
function recorded() {
  document.querySelector('#said').before(make('p', { className: 'state' }, '체험판에는 잴 서버가 없어서, 2026년 12월 30일에 진짜 서버를 켜고 5분 동안 연습용 손님을 보내며 남긴 기록을 보여 줍니다. 도중에 600석짜리 특가가 열려 4,000명이 줄을 섰습니다.'));
}

addEventListener('DOMContentLoaded', () => {
  notice();
  if (document.querySelector('#ask')) questions();
  if (document.querySelector('#charts')) recorded();
});
