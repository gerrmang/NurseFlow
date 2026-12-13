// Fictional only. The hospital CSV is a local importer fixture, never an official dataset.
export const hospitalId = 'B6-FICTIONAL-HOSPITAL';
export const hospitalName = 'B6 가상병원';
export const wardName = 'B6 가상 시연 병동';
export const teams = ['가상 A팀', '가상 B팀', '가상 C팀'];

/** Roster stage of each team member in team order: senior eligibility stays separate from the three career stages. */
const teamStages = [3, 3, 3, 2, 2, 2, 2, 1];
/** Rank names of the server's default career policy (팀장·과장·신규). The seed checks they exist. */
export const rankForStage = stage => (stage === 3 ? '팀장' : stage === 2 ? '과장' : '신규');

/** Fictional Korean names per team in team order (A1~A8, B1~B8, C1~C8), so demo screens read like a real ward. */
export const nurseNames = [
  ['김서연', '이하늘', '박민지', '최수빈', '정하은', '강유진', '조예린', '윤다현'],
  ['장서윤', '임지아', '한소율', '오채원', '서민서', '신예은', '권나연', '황지유'],
  ['안수아', '송하린', '류지원', '전은비', '홍세아', '고윤서', '문가은', '양시은'],
];

export const nurses = teams.flatMap((team, teamIndex) => teamStages.map((stage, index) => {
  return {
    displayName: nurseNames[teamIndex][index],
    // Four seniors a team: a senior slot on every D·E·N of a 31-day month is 93 senior days, more than three
    // seniors can work under the five-day consecutive limit (26 days each).
    team, stage, teamOrder: index + 1, seniorEligible: index < 4, rank: rankForStage(stage),
    // Dates are fixed fictional history; explicit stageOverride keeps the demo stable over time.
    careerStartedOn: `${2025 - stage * 2}-${String(index + 1).padStart(2, '0')}`,
  };
}));

/**
 * Fictional nurse accounts linked to a record, one per team, so the nurse screens can be opened locally.
 * `subject` is the fictional OIDC subject; it never names a real account.
 */
export const nurseAccounts = teams.map((team, teamIndex) => {
  const letter = 'ABC'[teamIndex];
  return { subject: `nurse-${letter.toLowerCase()}2`, nurse: nurseNames[teamIndex][1], hospitalJoinedOn: '2021-03' };
});
export const adminAccount = { subject: 'admin', label: '가상 병동 관리자' };

/**
 * Server default D/E/N (created with every ward): no break, so recognized and credit minutes are the full 480.
 * The seed only checks them; it never creates or overwrites shift types.
 */
export const shifts = [
  { code: 'D', displayName: '데이', kind: 'DAY', startTime: '07:00', endTime: '15:00', spansMidnight: false },
  { code: 'E', displayName: '이브닝', kind: 'EVENING', startTime: '15:00', endTime: '23:00', spansMidnight: false },
  { code: 'N', displayName: '나이트', kind: 'NIGHT', startTime: '23:00', endTime: '07:00', spansMidnight: true },
].map(shift => ({ ...shift, breakMinutes: 0, recognizedMinutes: 480, targetCreditMinutes: 480, active: true }));

/** Next calendar month in the ward time zone: the month the roster demo is made for. */
export function demoMonth(now = new Date()) {
  const [year, month] = new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Seoul', year: 'numeric', month: '2-digit' })
    .format(now).split('-').map(Number);
  return month === 12 ? `${year + 1}-01` : `${year}-${String(month + 1).padStart(2, '0')}`;
}

/**
 * Preferred days off for [month]: a fixed fictional spread over the month, 0~3 per nurse, with a few dates
 * many nurses want (to show conflicts on review). `by: 'nurse'` is submitted by the linked nurse account itself;
 * the rest are entered by the admin on the nurse's behalf. `status` is what the admin decides afterwards.
 */
export function offRequests(month) {
  const days = Number(new Date(Date.UTC(Number(month.slice(0, 4)), Number(month.slice(5, 7)), 0)).getUTCDate());
  const date = day => `${month}-${String(Math.min(day, days)).padStart(2, '0')}`;
  const linked = new Set(nurseAccounts.map(a => a.nurse));
  const statuses = ['CONFIRMED', 'SUBMITTED', 'CONFIRMED', 'REJECTED', 'SUBMITTED'];
  const requests = [];
  nurses.forEach((nurse, index) => {
    const count = index % 4; // 0, 1, 2, 3 days
    for (let i = 0; i < count; i++) {
      // Spread over the month; nurses 4 apart share some dates (24·25 collide on purpose).
      const day = i === 0 ? 24 + (index % 2) : 3 + ((index * 5 + i * 9) % 26);
      const by = linked.has(nurse.displayName) ? 'nurse' : 'admin';
      requests.push({ nurse: nurse.displayName, date: date(day), by,
        status: by === 'nurse' ? 'SUBMITTED' : statuses[(index + i) % statuses.length] });
    }
  });
  // Linked nurses (index 1 in each team → count 1) also get a second own request to show their list.
  for (const account of nurseAccounts) requests.push({ nurse: account.nurse, date: date(12), by: 'nurse', status: 'SUBMITTED' });
  // A nurse never holds two requests on one date; drop the later duplicate of the fixed spread.
  return requests.filter((r, i) => requests.findIndex(o => o.nurse === r.nurse && o.date === r.date) === i);
}
