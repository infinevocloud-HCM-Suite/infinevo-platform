const MODULE_ORDER = ['core', 'hrms', 'payroll'];

const MODULE_LABELS = {
  core: 'Core',
  hrms: 'HRMS',
  payroll: 'Payroll',
};

const READ_HINT_VERBS = new Set(['write', 'manage', 'approve', 'verify']);

const PAYOUT_VERBS = new Set(['approve', 'publish', 'export']);

/**
 * Derives a kebab-case role code from a role display name (mirrors `RoleServiceImpl.deriveCode`).
 */
export function deriveRoleCode(name) {
  if (!name || typeof name !== 'string') return '';
  let derived = name
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, '-')
    .replace(/^-+|-+$/g, '');
  if (derived.length > 64) {
    derived = derived.slice(0, 64).replace(/-+$/g, '');
  }
  return derived;
}

/**
 * Parses an action code `<module>.<resource>.<verb>` into its three parts.
 */
export function parseActionCode(code) {
  if (!code || typeof code !== 'string') return null;
  const parts = code.split('.');
  if (parts.length !== 3 || parts.some((p) => !p)) return null;
  return { module: parts[0], resource: parts[1], verb: parts[2] };
}

/**
 * Formats a snake_case resource or module segment into a readable title.
 */
export function formatSegmentLabel(segment) {
  if (!segment) return '';
  const words = segment.replace(/_/g, ' ').trim();
  return words.charAt(0).toUpperCase() + words.slice(1);
}

/**
 * Returns sensitivity badges for an action code (W-126.2 §2):
 * - "Salary data": `payroll.salary.*`, `payroll.run.view_amounts`, `payroll.payslip.*`,
 *   `payroll.bank_file.*`, `core.employee_bank.*`
 * - "Payout": `*.approve`, `*.publish`, `*.export`
 */
export function actionBadges(code) {
  if (!code || typeof code !== 'string') return [];
  const badges = [];
  if (
    code.startsWith('payroll.salary.') ||
    code === 'payroll.run.view_amounts' ||
    code.startsWith('payroll.payslip.') ||
    code.startsWith('payroll.bank_file.') ||
    code.startsWith('core.employee_bank.')
  ) {
    badges.push('Salary data');
  }
  const parsed = parseActionCode(code);
  if (parsed && PAYOUT_VERBS.has(parsed.verb)) {
    badges.push('Payout');
  }
  return badges;
}

/**
 * Groups the action catalogue by module then by resource, derived from `module.resource.verb`.
 */
export function groupActionsByModuleAndResource(actions) {
  if (!Array.isArray(actions) || actions.length === 0) return [];

  const byModule = new Map();

  for (const action of actions) {
    if (!action?.code) continue;
    const parsed = parseActionCode(action.code);
    const mod = parsed ? parsed.module : (action.module || 'core').toLowerCase();
    const res = parsed ? parsed.resource : 'general';

    if (!byModule.has(mod)) {
      byModule.set(mod, new Map());
    }
    const byResource = byModule.get(mod);
    if (!byResource.has(res)) {
      byResource.set(res, []);
    }
    byResource.get(res).push(action);
  }

  const sortedModules = [...byModule.keys()].sort((a, b) => {
    const ia = MODULE_ORDER.indexOf(a);
    const ib = MODULE_ORDER.indexOf(b);
    if (ia !== -1 && ib !== -1) return ia - ib;
    if (ia !== -1) return -1;
    if (ib !== -1) return 1;
    return a.localeCompare(b);
  });

  return sortedModules.map((mod) => {
    const byResource = byModule.get(mod);
    const resources = [...byResource.keys()]
      .sort((a, b) => a.localeCompare(b))
      .map((res) => ({
        resource: res,
        label: formatSegmentLabel(res),
        actions: [...byResource.get(res)].sort((a, b) => a.code.localeCompare(b.code)),
      }));

    return {
      module: mod,
      label: MODULE_LABELS[mod] || formatSegmentLabel(mod),
      resources,
    };
  });
}

/**
 * Ticking a `write`, `manage`, `approve` or `verify` verb suggests the matching `<module>.<resource>.read`
 * action when it exists in `allActionCodes` and is not already selected. Hint only.
 */
export function suggestReadDependency(tickedCode, selectedCodes, allActionCodes) {
  const parsed = parseActionCode(tickedCode);
  if (!parsed || !READ_HINT_VERBS.has(parsed.verb)) {
    return null;
  }
  const readCode = `${parsed.module}.${parsed.resource}.read`;
  const selected = selectedCodes instanceof Set ? selectedCodes : new Set(selectedCodes || []);
  const available = allActionCodes instanceof Set ? allActionCodes : new Set(allActionCodes || []);
  if (!available.has(readCode) || selected.has(readCode)) {
    return null;
  }
  return readCode;
}
