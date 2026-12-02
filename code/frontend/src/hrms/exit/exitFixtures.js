const OPEN = ['SUBMITTED', 'WAITING_HR', 'CONFIRMED'];

/**
 * One exit as `GET /api/v1/hrms/exits/{id}` answers it (W-103 §11), for the screen tests. The per-caller action
 * flags default to what the server tells HR for the fixture's status; a test overrides them for another caller.
 */
export function exitFixture(overrides = {}) {
  const exit = {
    id: 'exit-1',
    employeeId: 'emp-1',
    employeeName: 'Asha Rao',
    employeeNumber: 'E-001',
    dateOfJoining: '2022-04-01',
    reason: 'RESIGNATION',
    source: 'EMPLOYEE',
    status: 'CONFIRMED',
    noticeDate: '2026-11-10',
    requestedLastWorkingDay: '2026-12-10',
    lastWorkingDay: '2026-12-10',
    requiredNoticeDays: 30,
    noticeShortfallDays: null,
    employeeNote: 'Moving city',
    managerEmployeeId: 'emp-2',
    managerName: 'Ravi Kumar',
    managerDecision: 'AGREED',
    managerNote: 'Fine by me',
    managerDecidedAt: '2026-11-11T05:00:00Z',
    confirmedAt: '2026-11-12T05:00:00Z',
    confirmedByName: 'Neha Shah',
    clearanceTotal: 2,
    clearancePending: 1,
    clearance: [
      {
        id: 'c-1',
        code: 'ID_CARD_RETURNED',
        title: 'ID card returned',
        managerMayTick: false,
        sortOrder: 1,
        status: 'DONE',
        note: null,
        doneByName: 'Neha Shah',
        doneAt: '2026-11-13T05:00:00Z',
      },
      {
        id: 'c-2',
        code: 'HANDOVER_DONE',
        title: 'Work handed over',
        managerMayTick: true,
        sortOrder: 2,
        status: 'PENDING',
        note: null,
        doneByName: null,
        doneAt: null,
      },
    ],
    canMarkAsLeft: false,
    markAsLeftFrom: '2026-12-11',
    canWithdraw: false,
    settlementWarning: null,
    version: 3,
    createdAt: '2026-11-10T05:00:00Z',
    settlement: null,
    payrollModule: true,
    letters: [
      { kind: 'EXPERIENCE', available: false, notReadyReason: 'The experience letter is ready from the last working day, 10 December 2026.', issuedOn: null },
      { kind: 'RELIEVING', available: false, notReadyReason: 'The relieving letter is ready once the employee is marked as left.', issuedOn: null },
    ],
    ...overrides,
  };
  return {
    canAgree: false,
    canConfirm: exit.status === 'SUBMITTED' || exit.status === 'WAITING_HR',
    canChange: exit.status === 'CONFIRMED',
    canCancel: OPEN.includes(exit.status),
    ...exit,
  };
}

export const LETTER = {
  kind: 'EXPERIENCE',
  employeeName: 'Asha Rao',
  issuedOn: '2026-12-10',
  companyName: 'Acme Pvt Ltd',
  companyAddress: ['1 MG Road', 'Pune, Maharashtra 411001'],
  title: 'EXPERIENCE CERTIFICATE',
  addressee: 'TO WHOM IT MAY CONCERN',
  recipient: [],
  subject: null,
  salutation: null,
  paragraphs: [
    'This is to certify that Asha Rao (Employee No. E-001) was employed with Acme Pvt Ltd from 1 April 2022 to 10 December 2026.',
    'During this period we found Asha sincere and hard-working. We wish Asha every success in the future.',
  ],
  closing: 'For Acme Pvt Ltd',
  signatoryName: 'Neha Shah',
  signatoryTitle: 'HR Manager',
};
