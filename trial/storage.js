// 체험판의 기록을 적어 두는 곳. 보통은 localStorage다.
// 저장소를 막아 둔 틀(iframe) 안에서는 창의 이름에 적는다. 화면을 옮겨 다녀도 창은 그대로라서 닫을 때까지는 이어진다.

function usable(kind) {
  try {
    const storage = globalThis[kind];
    storage.setItem('zx-try', '1');
    storage.removeItem('zx-try');
    return storage;
  } catch {
    return null;
  }
}

const inWindow = prefix => {
  const read = () => { try { return JSON.parse(globalThis.name) ?? {}; } catch { return {}; } };
  const write = all => { if (typeof window !== 'undefined') window.name = JSON.stringify(all); };
  return {
    getItem: key => read()[prefix + key] ?? null,
    setItem: (key, value) => write({ ...read(), [prefix + key]: String(value) }),
    removeItem: key => { const { [prefix + key]: gone, ...rest } = read(); write(rest); },
  };
};

export const store = usable('localStorage') ?? inWindow('local-');

/** 화면은 방금 만든 예약과 대기 번호를 sessionStorage에 적는다. 막혀 있으면 같은 모양으로 갈아 끼운다. */
if (typeof window !== 'undefined' && !usable('sessionStorage')) Object.defineProperty(window, 'sessionStorage', { value: inWindow('session-') });
