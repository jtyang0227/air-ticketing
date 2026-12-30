import { api, fill, find, header, make, moment, press, sub } from './common.js';

await header();

let memory;
async function learn() {
  memory = await api('GET', '/agent/memory');
  const box = find('#gaps');
  if (!memory.gaps.length) fill(box, make('p', { class: 'soft' }, '모두 답했습니다. AIR가 모르는 질문을 받으면 여기에 쌓입니다.'));
  else fill(box, make('p', { class: 'soft' }, '답을 적어 넣으면 그때부터 AIR가 그 규칙으로 답합니다. 승인하지 않은 글은 기억이 되지 않습니다.'), memory.gaps.map(gap));
  notes();
}

function gap(g) {
  const problem = make('p', { class: 'error', role: 'alert' });
  const save = make('button', { class: 'button quiet' }, '기억에 넣기');
  const drop = make('button', { type: 'button', class: 'link', onclick: () => press(drop, problem, async () => { await api('POST', `/agent/memory/gaps/${g.id}/reject`); await learn(); }) }, '넣지 않기');
  return make('form', { class: 'gap', onsubmit: event => {
    event.preventDefault();
    const data = new FormData(event.target);
    press(save, problem, async () => { await api('POST', `/agent/memory/gaps/${g.id}/answer`, { title: data.get('title'), body: data.get('body') }); await learn(); });
  } }, make('p', {}, make('b', {}, g.question), sub(`${g.asked}번 물음, ${g.asked > 1 ? '마지막은 ' : ''}${moment(g.askedAt)}`)),
  make('label', { class: 'field' }, make('span', {}, '규칙 제목'), make('input', { name: 'title', required: true, maxlength: 200, autocomplete: 'off' })),
  make('label', { class: 'field' }, make('span', {}, '규칙 내용'), make('textarea', { name: 'body', required: true, maxlength: 1000, rows: 2 })),
  make('div', { class: 'actions' }, save, drop, problem));
}

function notes() {
  const word = find('#filter').value.trim();
  const found = memory.notes.filter(n => !word || `${n.id} ${n.title} ${n.body}`.includes(word));
  fill(find('#notes'), make('p', { class: 'soft small', style: 'margin: 12px 0' }, word ? `${found.length}개를 찾았습니다.` : `공개된 예약 시스템 명세와 국내 규정에서 배운 규칙 ${memory.notes.filter(n => n.kind === 'SPEC').length}개와 직원이 알려 준 규칙 ${memory.notes.filter(n => n.kind === 'LEARNED').length}개입니다.`),
    make('div', { class: 'list' }, found.map(n => make('details', { class: 'note' }, make('summary', {}, make('span', { class: 'soft num' }, n.id), ' ', n.title), make('p', {}, n.body), n.source && sub(`출처 ${n.source}`)))));
}
find('#filter').addEventListener('input', notes);
learn().catch(error => fill(find('#gaps'), make('p', { class: 'error' }, error.message)));
