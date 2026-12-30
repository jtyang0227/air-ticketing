// 체험판을 만든다. node trial/build.mjs [놓을 폴더]
// 화면은 서버의 static 폴더를 그대로 베끼고, 화면마다 start.js를 먼저 부르는 줄과 어떤 곳인지 알리는 줄만 넣는다.
import { cpSync, mkdirSync, readFileSync, readdirSync, rmSync, writeFileSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { readNotes } from './notes.mjs';

const root = resolve(import.meta.dirname, '..'), out = resolve(process.argv[2] ?? join(root, 'target/trial'));

rmSync(out, { recursive: true, force: true });
mkdirSync(join(out, 'trial'), { recursive: true });
cpSync(join(root, 'src/main/resources/static'), out, { recursive: true });
readdirSync(import.meta.dirname).filter(name => /\.(js|png)$/.test(name)).forEach(name => cpSync(join(import.meta.dirname, name), join(out, 'trial', name)));
writeFileSync(join(out, 'trial/notes.js'), `// 규칙 메모리의 노트. build.mjs가 src/main/resources/knowledge에서 만든다.\nexport const NOTES = [\n${readNotes().map(note => `  ${JSON.stringify(note)},\n`).join('')}];\n`);

// 진짜 항공권을 찾던 사람이 잘못 들어오지 않게 검색 결과에는 나오지 않게 하고, 링크를 보낸 곳에는 무엇인지 적어 준다.
const about = '지어낸 항공사 ZX항공에서 항공권을 예약해 보는 체험판입니다. 공부하려고 만들었고 실제 항공권은 발권되지 않습니다.';
const head = `<meta name="robots" content="noindex">
<meta name="description" content="${about}">
<meta property="og:title" content="ZX항공 예약 체험판">
<meta property="og:description" content="${about}">
<meta property="og:image" content="https://jtyang0227.github.io/air-ticketing/trial/cover.png">
<meta name="twitter:card" content="summary_large_image">
`;

// 체험판은 비밀번호를 묻지 않는다. 평소에 쓰는 비밀번호를 적는 사람이 없게 그 칸을 아예 빼고, 연습용 직원을 고르는 칸만 남긴다.
const login = join(out, 'desk-login.html');
writeFileSync(login, readFileSync(login, 'utf8').replace(/  <form id="enter"[^]*?<\/form>\n/, ''));

const pages = readdirSync(out).filter(name => name.endsWith('.html'));
for (const name of pages) {
  const page = readFileSync(join(out, name), 'utf8');
  writeFileSync(join(out, name), page.replace('<link rel="stylesheet"', head + '$&').replace('<script type="module"', '<script type="module" src="trial/start.js"></script>\n$&'));
}
console.log(`${out} 에 화면 ${pages.length}개를 만들었습니다.`);
