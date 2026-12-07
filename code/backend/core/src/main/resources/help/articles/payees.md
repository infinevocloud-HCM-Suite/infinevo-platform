---
id: payees
title: Add consultants, contractors and directors you pay by bill
summary: Record each consultant, contractor firm or director paid by bill, with PAN, payment kind, own TDS rate and lower-deduction certificates.
roles: payroll-officer, hr, tenant-admin
screen: /payroll/payees
action: payroll.payee.read
module: payroll
keywords: payee, payees, consultant, contractor, vendor, director sitting fees, lower deduction certificate, form 128, section 395, pan not linked, inoperative pan, hourly rate, daily rate
---
Who can do this: the payroll officer, HR or the tenant admin. Seeing payees needs the payee read permission; adding or changing them needs payee manage.

A payee is someone paid by bill, not by the pay run. There are two kinds:

- Linked person: a consultant or non-executive director who already has a person record, a login and timesheets. Their employment type must be one that is not paid by the pay run (for example Consultant). Their name, PAN and bank details come from their own record, so you keep them in one place.
- Outside: a contractor firm, agency or person with no record here. You enter their legal name, constitution (individual, HUF, firm, company or other), PAN, contact and bank details.

1. Open Payroll, then Payees and bills, and click New payee.
2. Choose Linked person and pick the person, or choose Outside and fill in the details.
3. Pick the payment kind. A contractor who is an individual or HUF uses Contractor (individual or HUF); a firm or company uses Contractor (firm, company or other).
4. Optional: an own TDS rate for this payee. A rate below the company's suggestion shows a warning and needs a reason.
5. Optional: a fee rate (hourly, daily, monthly or fixed), used when you bill from timesheet hours.
6. If the PAN is not linked with Aadhaar, tick "PAN not linked with Aadhaar". A missing or unlinked PAN means TDS at the no-PAN rate (20% suggested).
7. Click Save.

Lower-deduction certificate: open the payee, choose Certificates, then Add. Enter the certificate number, payment kind, rate (0 for nil), valid from and to, and the amount limit. Two certificates for the same kind cannot overlap.

To stop paying a payee, click Close and pick a date. Bills dated after it are refused; Reopen clears it.

The AI helper can look up a payee by name and propose adding an outside payee; you confirm before it is saved. Bank details are entered on the screen only.
