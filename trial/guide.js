// 이용 안내에 적는 숫자. 규칙이 실제로 쓰는 값을 그대로 준다.
import { EXIT_ROW_AGE, SEAT } from './boarding.js';
import { AGES, GROUP, WAIT_CLOSE, WAIT_HOLD } from './bookings.js';
import { TOLD_DELAY, WAIVED_DELAY } from './disruptions.js';
import { BAG } from './extras.js';
import { CHECK_IN_CLOSES, CHECK_IN_OPENS, MAX_SEATS, SALES_CLOSE } from './flights.js';
import { FREE_DAYS } from './tickets.js';

export const guide = () => ({
  maxSeats: MAX_SEATS, groupFrom: GROUP, salesCloseMinutes: SALES_CLOSE, checkInOpensMinutes: CHECK_IN_OPENS, checkInClosesMinutes: CHECK_IN_CLOSES, exitRowAge: EXIT_ROW_AGE,
  infantBelow: AGES.HELD_INFANT[1], childBelow: AGES.CHILD[1], waitlistPayMinutes: WAIT_HOLD, waitlistCloseMinutes: WAIT_CLOSE,
  toldDelayMinutes: TOLD_DELAY, waivedDelayMinutes: WAIVED_DELAY, waivedDays: FREE_DAYS, bag: BAG, seat: SEAT,
});
