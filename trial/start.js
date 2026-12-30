// 서버 없이 화면을 여는 체험판. 화면의 코드는 그대로 두고, 화면이 서버에 보내는 요청만 브라우저 안의 흉내 서버(server.js)로 돌린다.
// 화면의 코드보다 먼저 불려야 한다. 그 한 줄은 build.mjs가 넣는다.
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
  const { status, body } = answer(options.method, url.slice('/api'.length), { headers: options.headers, body: options.body && JSON.parse(options.body) });
  return new Response(body === undefined ? null : JSON.stringify(body), { status });
};

// ---------- 화면에 덧붙이는 말 ----------

const make = (tag, values, ...children) => {
  const node = Object.assign(document.createElement(tag), values);
  node.append(...children);
  return node;
};

/** GitHub Pages에서 열었으면 그 저장소의 주소를 알 수 있다. */
function source() {
  const [, owner] = /^([\w-]+)\.github\.io$/.exec(location.hostname) ?? [];
  return owner && `https://github.com/${owner}/${location.pathname.split('/')[1]}`;
}

function again() {
  startOver();
  Object.keys(sessionStorage).filter(key => key === 'booking' || key.startsWith('line-')).forEach(key => sessionStorage.removeItem(key));
  location.href = 'index.html';
}

function notice() {
  const code = source();
  document.querySelector('.notice .wrap').append(' 이 브라우저 안에서만 도는 체험판이라 적은 내용은 밖으로 나가지 않습니다. ',
    ...(code ? [make('a', { href: code }, '서버 코드 보기'), ' '] : []), make('button', { type: 'button', className: 'link', onclick: again }, '처음부터 다시'));
}

/** 체험판의 AIR는 AI를 부르지 않으므로, 무엇을 물을 수 있는지 먼저 보여 준다. */
function questions() {
  const form = document.querySelector('#ask'), text = document.querySelector('#text');
  const ask = question => make('li', {}, make('button', { type: 'button', className: 'link', onclick: () => { text.value = question; form.requestSubmit(); } }, question));
  form.after(make('div', { className: 'soft small', style: 'margin-top: 28px' },
    make('p', {}, '체험판의 AIR는 AI를 부르지 않습니다. 규칙을 묻는 말에는 진짜 AIR가 했던 답을 받아 둔 것으로, 값과 환불에는 이 브라우저의 예약을 셈해 답합니다. 모르는 질문은 직원 화면에 적어 둡니다.'),
    make('details', {}, make('summary', {}, '물어볼 수 있는 규칙 모두 보기'), make('ul', {}, ...ANSWERS.map(({ asks: [question] }) => ask(question))))));
}

addEventListener('DOMContentLoaded', () => {
  notice();
  if (document.querySelector('#ask')) questions();
});
