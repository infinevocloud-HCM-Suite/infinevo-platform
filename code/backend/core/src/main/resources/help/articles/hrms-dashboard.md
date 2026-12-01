---
id: hrms-dashboard
title: Read the HRMS dashboard
summary: See today's attendance, timesheets, projects, tasks, leave balances and team status in one place.
roles: hr
screen: /hrms/dashboard
keywords: hrms dashboard, dashboard, my day, waiting for me, my tasks, team today, overview, full day, leave balance, not clocked in
---
Who can do this: anyone whose role lets them see their own projects, their team's projects or timesheets, or approve timesheets. Each tile, chart and card shows only when your role allows it.

1. Open HRMS, then Dashboard. The date under the title is when the figures were taken.
2. Top KPI tiles show Today's hours (against your tenant's full-day hours cut-off), Open tasks (with overdue count), This week's timesheet hours and status, and either Team clocked in (for managers) or Active projects.
3. Charts in the middle give visual summaries and click-throughs:
   - Today's hours ring shows worked minutes against the tenant's full-day minimum hours ("Full day") and opens Attendance when clicked.
   - Tasks donut breaks down open tasks by status (To do, In progress, In review) with overdue count highlighted in red, and opens My work when clicked.
   - Timesheet hours compares this week and last week and opens that week's timesheet when clicked.
   - Project progress bars colour each project red when overdue (`end_date` past and under 100%), amber when due within 7 days and under 100%, or green otherwise; your own projects open My work and managed projects open the project page.
   - Leave balance bars show consumed and remaining days per non-expired leave type (shown when you hold `core.leave.read_own`) and open My leave when clicked.
   - Team today (managers only, not clickable) splits active direct reports into mutually exclusive buckets: Clocked in, WFH, On leave, and Not clocked in. "Not clocked in" simply means no clock session, WFH, or leave has been recorded today (for example on a weekend, holiday, or before a shift starts) — it never means absent. WFH and On leave counts are shown only when you hold `core.leave.read_team` or `core.leave.read`; otherwise those people are grouped under Not clocked in.
4. Detail tables at the bottom list Today, Timesheets, My projects, My tasks, and under Team: Projects I manage, Waiting for me (click an item to review or Go to approvals), and My team today.
