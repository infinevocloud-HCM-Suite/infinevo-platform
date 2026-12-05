import { describe, it, expect, vi, beforeEach } from 'vitest';
import { apiClient } from '@shared/api/client.js';
import { employmentTypeService, employmentTypeOptions, natureLabel } from './employmentTypeService.js';

vi.mock('@shared/api/client.js', () => ({
  apiClient: {
    get: vi.fn(),
    post: vi.fn(),
    put: vi.fn(),
    delete: vi.fn(),
  },
}));

describe('employmentTypeService', () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it('lists with activeOnly and unwraps the data', async () => {
    apiClient.get.mockResolvedValueOnce({ data: [{ id: 'et-1', name: 'Permanent' }] });
    const result = await employmentTypeService.list(true);
    expect(apiClient.get).toHaveBeenCalledWith('/v1/employment-types', { params: { activeOnly: true } });
    expect(result).toEqual([{ id: 'et-1', name: 'Permanent' }]);
  });

  it('gets one type through list-then-find, null when missing', async () => {
    apiClient.get.mockResolvedValue({ data: [{ id: 'et-1' }, { id: 'et-2' }] });
    expect(await employmentTypeService.get('et-2')).toEqual({ id: 'et-2' });
    expect(await employmentTypeService.get('nope')).toBeNull();
  });

  it('create, update, remove and make default hit the right paths', async () => {
    const body = { code: 'FIXED_TERM', name: 'Fixed-term', nature: 'EMPLOYEE', active: true };
    apiClient.post.mockResolvedValue({ data: {} });
    apiClient.put.mockResolvedValue({ data: {} });
    apiClient.delete.mockResolvedValue({});

    await employmentTypeService.create(body);
    expect(apiClient.post).toHaveBeenCalledWith('/v1/employment-types', body);
    await employmentTypeService.update('et-9', body);
    expect(apiClient.put).toHaveBeenCalledWith('/v1/employment-types/et-9', body);
    await employmentTypeService.remove('et-9');
    expect(apiClient.delete).toHaveBeenCalledWith('/v1/employment-types/et-9');
    await employmentTypeService.makeDefault('et-9');
    expect(apiClient.post).toHaveBeenCalledWith('/v1/employment-types/et-9/default');
  });
});

describe('employmentTypeOptions', () => {
  const TYPES = [
    { id: 'a', name: 'Permanent', active: true },
    { id: 'b', name: 'Probation', active: false },
  ];

  it('offers active types only', () => {
    expect(employmentTypeOptions(TYPES)).toEqual([{ value: 'a', label: 'Permanent' }]);
  });

  it('keeps the held type when it is inactive, and says so', () => {
    expect(employmentTypeOptions(TYPES, { id: 'b' })).toEqual([
      { value: 'a', label: 'Permanent' },
      { value: 'b', label: 'Probation (inactive)' },
    ]);
  });

  it('keeps the held type by its own name when the list does not hold it', () => {
    expect(employmentTypeOptions([], { id: 'c', name: 'Contract' })).toEqual([{ value: 'c', label: 'Contract' }]);
  });
});

describe('natureLabel', () => {
  it('prefers the server label, else maps the code', () => {
    expect(natureLabel({ nature: 'NON_EMPLOYEE', natureLabel: 'Not an employee' })).toBe('Not an employee');
    expect(natureLabel({ nature: 'APPRENTICE' })).toBe('Apprentice');
    expect(natureLabel(null)).toBeNull();
  });
});
