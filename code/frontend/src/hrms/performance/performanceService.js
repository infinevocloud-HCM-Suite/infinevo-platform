import { apiClient } from '@shared/api/client';

const CYCLES = '/v1/performance/cycles';
const REVIEWS = '/v1/performance/reviews';

const cycle = (id) => `${CYCLES}/${encodeURIComponent(id)}`;
const review = (id) => `${REVIEWS}/${encodeURIComponent(id)}`;
const list = (res) => (Array.isArray(res.data) ? res.data : []);

/**
 * Performance review API (W-106.1 section 4), one method per endpoint of PerformanceCycleController and
 * PerformanceReviewController. The endpoints answer the record bare, so every call returns res.data. Errors reject
 * with the client's error object: message, status, fieldErrors.
 */
export const performanceService = {
  async listCycles() {
    return list(await apiClient.get(CYCLES));
  },

  /** body: { name, periodStart, periodEnd, selfReviewDeadline, managerReviewDeadline }. Created in DRAFT. */
  async createCycle(body) {
    return (await apiClient.post(CYCLES, body)).data;
  },

  /** body: { selfReviewDeadline, managerReviewDeadline }; refused once the cycle is closed. */
  async updateDeadlines(id, body) {
    return (await apiClient.patch(cycle(id), body)).data;
  },

  async activateCycle(id) {
    return (await apiClient.post(`${cycle(id)}/activate`)).data;
  },

  async closeCycle(id) {
    return (await apiClient.post(`${cycle(id)}/close`)).data;
  },

  async getCycleSummary(id) {
    return (await apiClient.get(`${cycle(id)}/summary`)).data;
  },

  async getCycleReviews(id) {
    return list(await apiClient.get(`${cycle(id)}/reviews`));
  },

  async myReviews() {
    return list(await apiClient.get(`${REVIEWS}/my`));
  },

  /** body: { selfRating, comments }. */
  async submitSelfReview(id, body) {
    return (await apiClient.patch(`${review(id)}/self-submit`, body)).data;
  },

  async teamReviews() {
    return list(await apiClient.get(`${REVIEWS}/team`));
  },

  /** body: { managerRating, comments }. Final once saved. */
  async submitManagerReview(id, body) {
    return (await apiClient.patch(`${review(id)}/manager-submit`, body)).data;
  },

  /** HR sets or changes the rater of a review that is not completed. */
  async assignManager(id, managerId) {
    return (await apiClient.patch(`${review(id)}/manager`, { managerId })).data;
  },
};
