import { NEWS, api, arrive, fill, find, header, koreaNow, make, moment, press, speak, sub, unseen } from './common.js';

await header();

const problem = make('p', { class: 'error', role: 'alert' });
const state = n => n.startsAt > koreaNow() ? '예약함' : !n.endsAt || koreaNow() < n.endsAt ? '보이는 중' : '내림';

async function list() {
  const news = await api('GET', '/desk/news');
  const row = n => {
    const now = state(n);
    const close = make('button', { type: 'button', class: 'link', onclick: () => press(close, problem, async () => { await api('POST', `/desk/news/${n.id}/close`); if (editing?.id === n.id) write(null); await list(); }) }, now === '예약함' ? '지우기' : '지금 내리기');
    return make('tr', { class: now === '내림' ? 'old' : null }, make('td', {}, n.title, sub(`${NEWS[n.kind]}, ${now}${n.pinned && now !== '내림' ? ', 맨 위에 붙임' : ''}`)),
      make('td', { class: 'num' }, make('span', { class: 'whole' }, moment(n.startsAt)), n.endsAt && sub(make('span', { class: 'whole' }, `${moment(n.endsAt)}까지`))),
      make('td', { class: 'right' }, make('button', { type: 'button', class: 'link', onclick: () => { write(n); find('#what').scrollIntoView({ block: 'start' }); arrive(find('#what'), false); } }, now === '내림' ? '다시 쓰기' : '고치기'), now !== '내림' && make('p', {}, close)));
  };
  fill(find('#news'), news.length ? make('table', { class: 'posts' },
    make('thead', {}, make('tr', {}, ['제목', '올리는 때', unseen('할 일')].map(t => make('th', {}, t)))), make('tbody', {}, news.map(row))) : make('p', { class: 'soft' }, '아직 올린 공지가 없습니다.'), problem);
}

let editing;   // 고치고 있는 공지. 새로 쓰는 중이면 비어 있다

/** 내린 공지를 다시 쓰면 새 공지가 된다. 예전 글은 언제 무엇을 알렸는지 남아 있어야 한다. */
function write(n) {
  editing = n && state(n) !== '내림' ? n : null;
  const field = (label, input) => make('label', { class: 'field' }, make('span', {}, label), input);
  const message = make('p', { class: 'error', role: 'alert' }), button = make('button', { class: 'button' }, editing ? '고친 글 올리기' : '공지 올리기');
  const form = find('#write'), old = editing ?? { ...n, startsAt: koreaNow(), endsAt: null };
  find('#what').textContent = editing ? '공지 고치기' : '새 공지 쓰기';
  fill(form,
    make('div', { class: 'fields' },
      field('무엇에 관한 공지인가요', make('select', { name: 'kind' }, Object.entries(NEWS).map(([value, name]) => make('option', { value, selected: value === old.kind }, name)))),
      field('올리는 때', make('input', { name: 'startsAt', type: 'datetime-local', value: old.startsAt.slice(0, 16), required: true })),
      field('내리는 때, 비우면 계속', make('input', { name: 'endsAt', type: 'datetime-local', value: old.endsAt?.slice(0, 16) }))),
    make('div', { class: 'draft' },
      field('제목', make('input', { name: 'title', required: true, maxlength: 60, autocomplete: 'off', value: old.title })),
      field('글', make('textarea', { name: 'body', required: true, maxlength: 1000, rows: 7 }, old.body ?? ''))),
    make('label', { class: 'check' }, make('input', { type: 'checkbox', name: 'pinned', checked: Boolean(old.pinned) }), '맨 위에 붙이기'),
    make('div', { class: 'actions' }, button, editing && make('button', { type: 'button', class: 'button quiet', onclick: () => write(null) }, '고치지 않기'), message));
  form.onsubmit = event => {
    event.preventDefault();
    const of = name => form.elements[name].value;
    const body = { kind: of('kind'), title: of('title').trim(), body: of('body').trim(), startsAt: of('startsAt'), endsAt: of('endsAt') || null, pinned: form.elements.pinned.checked };
    press(button, message, async () => {
      if (editing) await api('PUT', `/desk/news/${editing.id}`, { ...body, version: editing.version });
      else await api('POST', '/desk/news', body);
      write(null);
      await list();
      find('h1').scrollIntoView({ block: 'start' });
      speak(`‘${body.title}’ 공지를 올렸습니다.`);
    }, () => find('h1'));
  };
}

write(null);
list().catch(error => fill(find('#news'), make('p', { class: 'error' }, error.message)));
