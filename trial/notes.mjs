// 규칙 메모리(knowledge 폴더의 노트)를 읽는다. 진짜 서버의 KnowledgeNotes와 Memory가 하는 일이다.
import { readFileSync, readdirSync } from 'node:fs';

const folder = new URL('../src/main/resources/knowledge/', import.meta.url);

export const readNotes = () => readdirSync(folder).sort().flatMap(file => readFileSync(new URL(file, folder), 'utf8').split(/^## /m).slice(1).map(block => {
  const lines = block.split('\n'), field = name => lines.find(l => l.startsWith(name)).slice(name.length);
  const [, id, title] = /^(\S+) (.*)$/.exec(lines[0]);
  return { id, kind: 'SPEC', title, body: `${field('뜻: ')} 우리 항공사: ${field('우리 항공사: ')}`, source: field('출처: ') };
}));
