import { describe, expect, it } from 'vitest';
import { formatClock, formatMoney, pluralize, seatLabel } from './format';

describe('formatMoney', () => {
  it('drops the cents when there are none', () => {
    expect(formatMoney(8500)).toBe('$85');
    expect(formatMoney(0)).toBe('$0');
  });

  it('keeps the cents when there are some', () => {
    expect(formatMoney(8550)).toBe('$85.50');
    expect(formatMoney(1234567)).toBe('$12,345.67');
  });
});

describe('formatClock', () => {
  it('pads seconds and never shows negative time', () => {
    expect(formatClock(300)).toBe('5:00');
    expect(formatClock(125)).toBe('2:05');
    expect(formatClock(9)).toBe('0:09');
    expect(formatClock(-3)).toBe('0:00');
  });
});

describe('wording helpers', () => {
  it('describes a seat the way it is printed on a ticket', () => {
    expect(seatLabel({ section: 'Balcony', row: 'C', number: 12 })).toBe('Balcony, row C, seat 12');
  });

  it('pluralizes counts', () => {
    expect(pluralize(1, 'seat')).toBe('1 seat');
    expect(pluralize(3, 'seat')).toBe('3 seats');
    expect(pluralize(0, 'seat')).toBe('0 seats');
  });
});
