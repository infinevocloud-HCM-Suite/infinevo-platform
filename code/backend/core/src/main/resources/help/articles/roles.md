---
id: roles
title: What a role is and how to create, clone, edit or archive one
summary: View system and custom roles, build configurable roles with live menu preview, and archive unused roles.
roles: tenant-admin
screen: /roles
keywords: role, roles, permission, permissions, access rights, clone role, create role, edit role, archive role, role builder
---
Who can do this: anyone whose role holds `core.role.read` can open Roles. Creating, cloning, editing or archiving roles needs `core.role.manage`.

A role is a set of actions a person is allowed to do. Protected roles (`tenant-admin`, `platform-admin`, `employee`) cannot be edited or archived, while configurable roles (`hr`, `manager`, `payroll-officer`, `finance`, and any role you create) can be tailored to your company.

1. Open Organisation, then Roles.
2. Turn on Show archived to include archived roles in the table.
3. Select New role to build one from scratch, or use Copy from inside the drawer to start from an existing role's permissions.
4. Select Clone on any role — including Protected roles — to copy its permissions into a new configurable role.
5. Tick permissions grouped by module and resource. Permissions marked Salary data expose pay figures, and Payout permissions approve, publish or export payments.
6. Ticking a write, manage, approve or verify permission suggests the matching read permission as a hint.
7. Check Menu preview inside the drawer to see which screens the selected permissions unlock before you save.
8. Select Edit to update a configurable role's name or permissions, or Archive to remove an unused role (or archive one still held by users).

To assign roles to people, open Users & access and read the article "Give a person a login and a role".

## Ask the AI helper

The AI helper can list your roles and their permissions, and propose a new role, a change to a role, or archiving one. Nothing changes until you press Confirm on the card, and you can only give permissions you hold yourself. For example:

- "Make a Junior payroll role like Payroll officer but without View pay run amounts."
- "Give the HR role View payroll runs."
- "Archive the Interns role."
