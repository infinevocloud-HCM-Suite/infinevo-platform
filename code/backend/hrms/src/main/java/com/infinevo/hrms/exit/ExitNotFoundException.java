package com.infinevo.hrms.exit;

/** No such exit, clearance item or checklist item the caller may see: a 404, never a 403 (W-103 §9). */
public class ExitNotFoundException extends RuntimeException {

    public ExitNotFoundException(String message) {
        super(message);
    }
}
