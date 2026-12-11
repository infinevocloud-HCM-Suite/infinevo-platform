import { useEffect, useRef } from 'react';
import dayjs from 'dayjs';

/**
 * Safely validates a router `state.from` return URL against allowed route prefixes.
 * Rejects protocol-relative or external URLs and falls back to `fallback`.
 */
export function resolveBackTarget(from, allowedPrefixes, fallback) {
  if (typeof from !== 'string' || !from.startsWith('/') || from.startsWith('//')) {
    return fallback;
  }
  const prefixes = Array.isArray(allowedPrefixes) ? allowedPrefixes : [allowedPrefixes];
  const matched = prefixes.some((prefix) => {
    if (!prefix) return false;
    if (prefix.endsWith('/')) return from.startsWith(prefix);
    return from === prefix || from.startsWith(`${prefix}?`) || from.startsWith(`${prefix}/`);
  });
  return matched ? from : fallback;
}

/** Builds `${basePath}?${qs}` from a plain query object, omitting empty entries. */
export function buildReturnUrl(basePath, queryObj) {
  const qs = new URLSearchParams(queryObj || {}).toString();
  return qs ? `${basePath}?${qs}` : basePath;
}

/** Parses a positive integer URL query parameter, returning `fallback` when missing or invalid. */
export function parsePositiveInt(value, fallback) {
  const n = Number.parseInt(value || '', 10);
  return Number.isInteger(n) && n > 0 ? n : fallback;
}

/** Parses a strict YYYY-MM-DD query parameter into a valid dayjs instance, or `null`. */
export function parseIsoDate(value) {
  if (!value || !/^\d{4}-\d{2}-\d{2}$/.test(value)) return null;
  const parsed = dayjs(value);
  return parsed.isValid() ? parsed : null;
}

/**
 * Tracks a ref to the focused table row (`focus` URL param) and scrolls it into view
 * once loading finishes. Provides `focusedRowRef` and `isFocusedRow(id)`.
 */
export function useRowFocus(focusId, loading, data) {
  const focusedRowRef = useRef(null);

  useEffect(() => {
    if (
      !loading &&
      focusId != null &&
      focusId !== '' &&
      focusedRowRef.current &&
      typeof focusedRowRef.current.scrollIntoView === 'function'
    ) {
      focusedRowRef.current.scrollIntoView({ block: 'center' });
    }
  }, [loading, focusId, data]);

  const isFocusedRow = (id) =>
    focusId != null && focusId !== '' && id != null && String(id) === String(focusId);

  return {
    focusedRowRef,
    isFocusedRow,
    rowClassName: (record, key = 'id') => (isFocusedRow(record?.[key]) ? 'row-focused' : ''),
    rowRefFor: (id) => (isFocusedRow(id) ? focusedRowRef : undefined),
  };
}
