---
role: hr
title: HR
actions: core.employee.create, core.leave_type.manage, hrms.exit.manage, core.org.manage
---
## Every day
- Act on the requests that reach HR. {screen:core.approvals.inbox} {article:approve-request}
- Check who is on leave and who has asked for leave. {screen:core.leave.requests} {article:leave-requests-review}
- Check the work-from-home requests. {screen:core.wfh.requests} {article:wfh-requests-review}
- Check the attendance log for missed clock-ins. {screen:hrms.attendance_log} {article:attendance-log}
- Look at the requests to fix attendance. {screen:hrms.regularizations_all} {article:regularizations-review}

## Every week
- Keep the departments right. {screen:core.org.departments} {article:departments}
- Keep the designations right. {screen:core.org.designations} {article:designations}
- Keep the work locations right. {screen:core.org.locations} {article:work-locations}
- Keep the employment types right, and which one is the default. {screen:core.org.employment_types} {article:employment-types}

## Before month end
- Enter each employee's loss of pay days for the month. {screen:hrms.loss_of_pay} {article:loss-of-pay}
- Check everyone's overtime before payroll. {screen:hrms.overtime_all} {article:overtime-review}

## When someone joins
- Add the new employee. {screen:core.employee} {article:add-employee} {action:core.employee.create}
- Add many employees at once from a file. {screen:core.employee} {article:import-employees} {action:core.employee.create}
- Keep the onboarding checklist for new joiners right. {screen:core.settings.onboarding} {article:onboarding-settings}

## When someone leaves
- When someone leaves: record or confirm the exit, tick the clearance, open the letters. {screen:hrms.exits} {action:hrms.exit.manage}
- Keep the exit checklist and the letters' signatory right. {screen:hrms.exit_settings} {action:hrms.exit.manage}

## At review time
- Run a performance review cycle: create it, activate it, follow its progress, rate or assign the reviews with no manager, then close it. {screen:hrms.performance_cycles} {action:hrms.performance.manage}

## Once a year
- Review the leave types and their rules. {screen:core.leave.types} {article:leave-types}
- Give everyone the new year's leave. {screen:core.leave.allocations} {article:leave-allocations}
- Load leave balances for many employees from a file. {screen:core.leave.import} {article:leave-import}
- Before the new leave year: give next year's leave and check what carries forward and what lapses. {screen:core.leave.allocations} {article:year-end-leave}
- Publish the year's holidays. {screen:hrms.holidays} {article:holidays} {action:core.holiday.manage}
- Review the work-from-home policies. {screen:core.wfh.policies} {article:wfh-policies}
- Give everyone the new year's work-from-home days. {screen:core.wfh.allocations} {article:wfh-allocations}
- Load work-from-home quotas for many employees from a file. {screen:core.wfh.import} {article:wfh-import}
- Review the attendance rules: full-day hours and regularization limits. {screen:hrms.attendance_settings} {article:attendance-settings}
