-- Migration: V300__employee_earning_payouts.sql
-- Description: W-124.1 payout months and an amount per month on a variable earning line, and the
-- employee's in-CTC override. Existing variable quarterly, half-yearly and yearly lines get their
-- frequency's default months at annual / n (annual unchanged, so what they pay is unchanged apart
-- from the waiting period, which W-124.1 drops). Every variable line also stores the component's
-- in-CTC setting as it is today, so a later change to the component leaves saved versions as they are.

ALTER TABLE payroll.employee_earning
    ADD COLUMN payouts JSONB,
    ADD COLUMN is_included_in_ctc BOOLEAN;

COMMENT ON COLUMN payroll.employee_earning.payouts IS
    'W-124.1: [{"month":1-12,"amount":n}] for a variable earning paid quarterly, half-yearly or yearly; null otherwise';
COMMENT ON COLUMN payroll.employee_earning.is_included_in_ctc IS
    'W-124.1: whether this variable line counts toward CTC, stored at save; the component setting is only the default for a new line; null = component setting (non-variable lines)';

UPDATE payroll.employee_earning ee
SET is_included_in_ctc = e.is_included_in_ctc
FROM payroll.earning e
WHERE e.id = ee.component_id AND e.tenant_id = ee.tenant_id AND e.is_variable;

WITH periodic AS (
    SELECT ee.id,
           ee.annual_amount,
           CASE
               WHEN lower(COALESCE(ee.earning_frequency, e.earning_frequency)) LIKE '%half%' THEN ARRAY[1, 7]
               WHEN lower(COALESCE(ee.earning_frequency, e.earning_frequency)) LIKE '%quart%' THEN ARRAY[1, 4, 7, 10]
               WHEN lower(COALESCE(ee.earning_frequency, e.earning_frequency)) LIKE '%year%'
                 OR lower(COALESCE(ee.earning_frequency, e.earning_frequency)) LIKE '%annual%' THEN ARRAY[1]
           END AS months
    FROM payroll.employee_earning ee
    JOIN payroll.earning e ON e.id = ee.component_id AND e.tenant_id = ee.tenant_id
    WHERE e.is_variable
),
plans AS (
    SELECT p.id,
           jsonb_agg(
               jsonb_build_object(
                   'month', m.month,
                   'amount',
                   CASE
                       WHEN m.ord < cardinality(p.months)
                           THEN round(p.annual_amount / cardinality(p.months), 4)
                       ELSE p.annual_amount - round(p.annual_amount / cardinality(p.months), 4) * (cardinality(p.months) - 1)
                   END)
               ORDER BY m.ord) AS payouts
    FROM periodic p
    CROSS JOIN LATERAL unnest(p.months) WITH ORDINALITY AS m(month, ord)
    WHERE p.months IS NOT NULL
    GROUP BY p.id
)
UPDATE payroll.employee_earning ee
SET payouts = plans.payouts
FROM plans
WHERE ee.id = plans.id;
