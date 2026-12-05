import { createService } from '@shared/api/createService.js';
import { apiClient } from '@shared/api/client.js';

const BASE = '/v1/employment-types';
const baseService = createService(BASE);

/** The four natures the server knows (EmploymentNature, W-125.1). HR picks one; it never adds one. */
export const NATURE_OPTIONS = [
  {
    value: 'EMPLOYEE',
    label: 'Employee',
    help: 'Paid by salary payroll.',
  },
  {
    value: 'APPRENTICE',
    label: 'Apprentice',
    help: 'Paid by salary payroll; PF and ESI are usually off.',
  },
  {
    value: 'NON_EMPLOYEE',
    label: 'Not an employee',
    help: 'Kept out of salary payroll; paid by bills.',
  },
  {
    value: 'NON_EXEC_DIRECTOR',
    label: 'Non-executive director',
    help: 'Kept out of salary payroll; paid sitting fees.',
  },
];

/** The nature in words: the server's label when it sent one, else ours. */
export function natureLabel(type) {
  if (!type) return null;
  if (type.natureLabel) return type.natureLabel;
  return NATURE_OPTIONS.find((n) => n.value === type.nature)?.label || type.nature || null;
}

/**
 * Options for an employment type select: the active types, plus the one the employee already holds
 * when it has since been made inactive, so the record still shows what it says.
 *
 * @param {Array} types the list from the API
 * @param {{id?: string, name?: string, code?: string}} [held] the type on the record, if any
 */
export function employmentTypeOptions(types, held) {
  const options = (types || [])
    .filter((t) => t.active !== false)
    .map((t) => ({ value: t.id, label: t.name }));
  if (held?.id && !options.some((o) => String(o.value) === String(held.id))) {
    const found = (types || []).find((t) => String(t.id) === String(held.id));
    const name = found?.name || held.name || held.code || 'Current type';
    // "(inactive)" only when the list says so; a list that could not be read says nothing.
    options.push({ value: held.id, label: found && found.active === false ? `${name} (inactive)` : name });
  }
  return options;
}

export const employmentTypeService = {
  ...baseService,
  async list(activeOnly = false) {
    const res = await apiClient.get(BASE, { params: { activeOnly } });
    return res?.data !== undefined ? res.data : res;
  },
  /** The API has no single-type read: list-then-find, as work locations do. */
  async get(id) {
    const all = await this.list(false);
    return (Array.isArray(all) ? all : []).find((t) => String(t.id) === String(id)) || null;
  },
  async makeDefault(id) {
    const res = await apiClient.post(`${BASE}/${id}/default`);
    return res?.data !== undefined ? res.data : res;
  },
};
