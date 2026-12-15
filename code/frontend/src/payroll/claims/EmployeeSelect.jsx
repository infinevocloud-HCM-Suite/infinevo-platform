import { useCallback, useEffect, useRef, useState } from 'react';
import PropTypes from 'prop-types';
import { Select } from 'antd';
import { claimService } from './claimService.js';
import { employeeLabel } from './claimLabels.js';

/**
 * Employee picker over core's `GET /v1/employees?q=` (W-47.4 §5), shared by the claim list filter,
 * the deduction list filter and the deduction grid. A failed search leaves the options empty; the
 * picker never invents rows. A value the search did not bring back (a deep link such as
 * `?employeeId=`, or a pick followed by another search) is read by id so the box shows the name,
 * not the raw id.
 */
export function EmployeeSelect({
  value,
  onChange,
  placeholder = 'Search employee',
  status,
  style,
  ariaLabel,
  employmentNature,
}) {
  const [options, setOptions] = useState([]);
  const [loading, setLoading] = useState(false);
  const [chosen, setChosen] = useState(null);
  const seq = useRef(0);
  const lookedUp = useRef(null);

  const search = useCallback(async (q) => {
    const mine = ++seq.current;
    setLoading(true);
    try {
      const rows = employmentNature
        ? await claimService.searchEmployees(q, { employmentNature })
        : await claimService.searchEmployees(q);
      if (mine === seq.current) {
        setOptions((rows || []).map((emp) => ({ value: emp.id, label: employeeLabel(emp) })));
      }
    } catch {
      if (mine === seq.current) setOptions([]);
    } finally {
      if (mine === seq.current) setLoading(false);
    }
  }, [employmentNature]);

  useEffect(() => {
    search('');
  }, [search]);

  useEffect(() => {
    if (!value || chosen?.value === value || lookedUp.current === value) return undefined;
    lookedUp.current = value;
    let live = true;
    Promise.resolve()
      .then(() => claimService.getEmployee(value))
      .then((emp) => {
        if (live && emp?.id === value) setChosen({ value: emp.id, label: employeeLabel(emp) });
      })
      .catch(() => {
        // Not readable: the box shows what it can, as before.
      });
    return () => {
      live = false;
      if (lookedUp.current === value) lookedUp.current = null;
    };
  }, [value, chosen]);

  const shown =
    value && chosen?.value === value && !options.some((o) => o.value === value) ? [chosen, ...options] : options;

  return (
    <Select
      showSearch
      allowClear
      value={value}
      onChange={(v, option) => {
        setChosen(v ? { value: v, label: option?.label } : null);
        onChange?.(v ?? undefined);
      }}
      onSearch={search}
      filterOption={false}
      options={shown}
      loading={loading}
      placeholder={placeholder}
      status={status}
      style={style}
      aria-label={ariaLabel}
    />
  );
}

EmployeeSelect.propTypes = {
  value: PropTypes.string,
  onChange: PropTypes.func,
  placeholder: PropTypes.string,
  status: PropTypes.string,
  style: PropTypes.object,
  ariaLabel: PropTypes.string,
  employmentNature: PropTypes.string,
};
