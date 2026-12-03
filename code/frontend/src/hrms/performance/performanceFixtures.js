/** Reviews and cycles as the W-106.1 endpoints answer them, for the screen tests. */
export function reviewFixture(overrides = {}) {
  return {
    id: 'review-1',
    cycleId: 'cycle-1',
    cycleName: 'FY 2026 annual',
    cycleStatus: 'ACTIVE',
    selfReviewDeadline: '2026-11-30',
    managerReviewDeadline: '2026-12-10',
    employeeId: 'emp-1',
    employeeName: 'Asha Rao',
    employeeNumber: 'E-001',
    managerId: 'emp-2',
    managerName: 'Ravi Kumar',
    selfRating: null,
    selfComments: null,
    selfSubmittedAt: null,
    managerRating: null,
    managerComments: null,
    managerSubmittedAt: null,
    status: 'PENDING_SELF_REVIEW',
    canSelfReview: false,
    canRate: false,
    ...overrides,
  };
}

export function cycleFixture(overrides = {}) {
  return {
    id: 'cycle-1',
    name: 'FY 2026 annual',
    periodStart: '2026-04-01',
    periodEnd: '2027-03-31',
    selfReviewDeadline: '2026-11-30',
    managerReviewDeadline: '2026-12-10',
    status: 'ACTIVE',
    activatedAt: '2026-11-01T05:00:00Z',
    closedAt: null,
    createdAt: '2026-10-25T05:00:00Z',
    updatedAt: '2026-11-01T05:00:00Z',
    ...overrides,
  };
}

export const SUMMARY = {
  cycleId: 'cycle-1',
  cycleName: 'FY 2026 annual',
  status: 'ACTIVE',
  totalReviews: 4,
  completedReviews: 1,
  pendingSelfReviews: 1,
  pendingManagerReviews: 2,
  unassignedReviews: 1,
  completionPercent: 25,
  averageRating: 4,
};
