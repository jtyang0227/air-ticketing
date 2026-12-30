import { NEWS, api, fill, find, header, make, shortDay } from './common.js';

header();

const list = await api('GET', '/news').catch(error => fill(find('#news'), make('p', { class: 'error' }, error.message)));
if (list) {
  fill(find('#news'), list.length ? list.map(n => make('details', { id: n.id }, make('summary', {}, make('span', { class: 'soft' }, NEWS[n.kind]), make('b', {}, n.title), make('span', { class: 'soft num' }, shortDay(n.startsAt))),
    n.body.split(/\n{2,}/).map(p => make('p', {}, p)))) : make('p', { class: 'soft' }, '지금 알릴 것이 없습니다.'));
  open();
}

/** 첫 화면에서 고른 공지를 펼친다. 고르지 않았으면 맨 위의 것을 펼친다. */
function open() {
  const picked = document.getElementById(location.hash.slice(1)) ?? find('#news details');
  if (!picked) return;
  picked.open = true;
  if (location.hash) picked.scrollIntoView({ block: 'center' });
}
addEventListener('hashchange', open);
