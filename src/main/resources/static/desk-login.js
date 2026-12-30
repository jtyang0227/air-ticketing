import { DUTY, api, fill, find, header, make, press, sub } from './common.js';

header();

const form = find('#enter'), message = find('#message');
/** 로그인한 뒤에 갈 곳. 주소를 꾸며 다른 사이트로 보내지 못하게, 우리 직원 화면의 이름만 받는다. */
const asked = new URLSearchParams(location.search).get('next') ?? '';
const next = /^(desk|gate)[a-z-]*\.html(\?[^#]*)?$/.test(asked) ? asked : 'desk.html';

const enter = (button, loginId, password) => press(button, message, async () => {
  await api('POST', '/staff/login', new URLSearchParams({ loginId, password }));
  location.replace(next);
});

form?.addEventListener('submit', event => {
  event.preventDefault();
  enter(find('button', form), form.elements.loginId.value.trim(), form.elements.password.value);
});

/** 연습용 서버만 직원과 비밀번호를 알려 준다. 그 기능을 끈 서버에는 없는 주소라 이 칸이 보이지 않는다. */
async function practice() {
  const { password, staff } = await api('GET', '/practice/staff');
  fill(find('#practice tbody'), staff.map((who, i) => make('tr', {}, make('td', {}, make('b', {}, who.name), sub(who.duties.map(duty => DUTY[duty]).join(', '))),
    make('td', { class: 'right' }, make('button', { type: 'button', class: i ? 'button quiet' : 'button', 'aria-label': `${who.name}, 들어가기`, onclick: event => enter(event.currentTarget, who.loginId, password) }, '들어가기')))));
  if (form) fill(find('#hint'), `직접 적어 보려면 아이디는 ${staff.map(who => who.loginId).join(', ')}이고, 비밀번호는 모두 `, make('b', { class: 'whole' }, password), '입니다. 이 칸은 연습용 서버에서만 보입니다.');
  find('#practice').hidden = false;
}

// 이미 들어와 있으면 바로 보낸다. 들어와 있지 않다는 답에도 로그인에 쓸 표가 쿠키로 온다.
api('GET', '/staff/me').then(() => location.replace(next), error => { if (error.code !== 'LOGIN') message.textContent = error.message; });
practice().catch(error => { if (error.code !== 404) console.error(error); });
