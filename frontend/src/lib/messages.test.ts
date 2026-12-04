import { describe, expect, it } from 'vitest';
import { ApiError } from '../api/client';
import { describeError, isDefiniteAnswer } from './messages';

describe('describeError', () => {
  it('explains a lost seat and what to do next', () => {
    const message = describeError(new ApiError(409, 'SEAT_UNAVAILABLE', 'raw server text'));

    expect(message).toMatch(/got one of those seats first/);
    expect(message).not.toContain('raw server text');
  });

  it('includes the wait when the server says how long', () => {
    expect(describeError(new ApiError(429, 'RATE_LIMITED', 'x', {}, 12))).toContain('12 seconds');
    expect(describeError(new ApiError(429, 'RATE_LIMITED', 'x'))).toContain('Wait a moment');
  });

  it('falls back to the server message for codes it does not know', () => {
    expect(describeError(new ApiError(409, 'SOMETHING_NEW', 'Specific server explanation'))).toBe(
      'Specific server explanation',
    );
  });

  it('has a generic answer for errors that did not come from the API', () => {
    expect(describeError(new Error('boom'))).toMatch(/Something went wrong/);
  });
});

describe('isDefiniteAnswer', () => {
  it('is true only when the server understood the request and refused it', () => {
    expect(isDefiniteAnswer(new ApiError(409, 'SEAT_UNAVAILABLE', ''))).toBe(true);
    expect(isDefiniteAnswer(new ApiError(503, 'UNEXPECTED', ''))).toBe(false);
    expect(isDefiniteAnswer(new ApiError(0, 'NETWORK', ''))).toBe(false);
    expect(isDefiniteAnswer(new Error('boom'))).toBe(false);
  });
});
