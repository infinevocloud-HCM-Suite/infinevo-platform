import { describe, it, expect } from 'vitest';
import { chartColors } from './chartColors.js';

describe('chartColors', () => {
  it('maps semantic meanings directly from the theme tokens', () => {
    const token = {
      colorSuccess: 'green-token',
      colorWarning: 'amber-token',
      colorError: 'red-token',
      colorPrimary: 'blue-token',
      colorTextSecondary: 'slate-token',
    };

    expect(chartColors(token)).toEqual({
      positive: 'green-token',
      warning: 'amber-token',
      danger: 'red-token',
      primary: 'blue-token',
      muted: 'slate-token',
    });
  });
});
