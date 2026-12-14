---
id: run-payroll
title: Run payroll for a month, step by step
summary: Create a pay run, lock it, compute it, approve it and mark it paid.
roles: payroll-officer
screen: /payroll/runs
keywords: run payroll, pay run, payrun, process salary, salary processing, payroll month, bank file, compute payroll
---
Who can do this: the payroll officer, or anyone whose role lets them run payroll. Each button shows only to those allowed to use it.

1. Open Payroll, then Payroll runs. Pay Runs lists every run with its Status.
2. Click New Run, choose the month under Select Pay Period and create it. It starts as DRAFT.
3. Open the run. Check loss of pay and other inputs first, then click Lock and confirm. Locking freezes pay inputs.
4. Click Compute and confirm. When it shows COMPUTED, check Total Gross, Total Deductions and Total Net Pay, and the employees. Consultants and non-executive directors (an employment type whose nature is non-employee or non-executive director) are skipped with "Not an employee (paid by bill)": they are paid by bill, not by the pay run.
5. Click Approve and confirm. Approved figures can no longer be recomputed.
6. Click Download Bank File to get the salary payment file for your bank.
7. After the bank pays, click Pay, enter the Date paid and click Mark paid. Payslips are then ready for employees.

Roles that hold `payroll.run.read` and `payroll.run.execute` without `payroll.run.view_amounts` run a blind pay run: they can create, lock, refresh scheduled earnings, compute, cancel, and see included or skipped headcounts, while all money totals, per-employee salary amounts, line breakdowns, and Excel exports stay hidden.
