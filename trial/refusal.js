/** 서버가 거절할 때의 답. 화면은 code로 가르고 detail을 그대로 보여 준다. */
export class Refusal extends Error {
  constructor(status, code, detail) {
    super(detail);
    Object.assign(this, { status, code, detail });
  }
}

export const invalid = (code, detail) => new Refusal(400, code, detail);
export const notFound = (code, detail) => new Refusal(404, code, detail);
export const conflict = (code, detail) => new Refusal(409, code, detail);
