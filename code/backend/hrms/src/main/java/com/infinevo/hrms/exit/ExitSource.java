package com.infinevo.hrms.exit;

/** Who started an exit (W-103 §6): the employee from {@code /me}, HR on the screen, or HR through the AI helper. */
public enum ExitSource {
    EMPLOYEE,
    HR,
    AI
}
