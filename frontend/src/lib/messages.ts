import { ApiError } from '../api/client';

/**
 * What to tell the buyer when a request fails. Keyed on the backend's error code so
 * the wording lives in one place and stays consistent across screens.
 */
export function describeError(error: unknown): string {
  if (!(error instanceof ApiError)) {
    return 'Something went wrong. Try again in a moment.';
  }
  switch (error.code) {
    case 'SEAT_UNAVAILABLE':
      return 'Someone else got one of those seats first. The map is up to date now, so pick again.';
    case 'PENDING_ORDER_EXISTS':
      return 'You already have seats on hold for this event. Pay for them or cancel that order first.';
    case 'NOT_ADMITTED':
      return 'It is not your turn yet. Keep this page open and you will be let in.';
    case 'EVENT_NOT_ON_SALE':
      return 'Tickets for this event are not on sale right now.';
    case 'ORDER_NOT_PAYABLE':
      return 'This order can no longer be paid. Its hold ran out or it was already settled.';
    case 'ORDER_NOT_PENDING':
      return 'This order is already settled, so it cannot be cancelled.';
    case 'EMAIL_TAKEN':
      return 'An account with that email already exists. Sign in instead.';
    case 'RATE_LIMITED':
      return error.retryAfterSeconds
        ? `You are going too fast. Try again in ${error.retryAfterSeconds} seconds.`
        : 'You are going too fast. Wait a moment and try again.';
    case 'VALIDATION_FAILED':
      return 'Some details need fixing. Check the highlighted fields.';
    default:
      return error.message;
  }
}

/** True when the server gave a definite answer, as opposed to the request possibly never arriving. */
export function isDefiniteAnswer(error: unknown): boolean {
  return error instanceof ApiError && error.status >= 400 && error.status < 500;
}
