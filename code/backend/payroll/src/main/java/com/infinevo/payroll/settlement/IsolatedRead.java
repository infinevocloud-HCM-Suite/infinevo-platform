package com.infinevo.payroll.settlement;

import java.util.function.Supplier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs a read in a read-only transaction of its own (W-90.3). The settlement reads salary, leave and
 * tax through services that throw when something is missing (no salary in an earlier month, no
 * declaration). Inside the caller's transaction such a throw marks it rollback-only even when it is
 * caught, and the save then fails at commit. In a transaction of its own it does not.
 */
@Component
public class IsolatedRead {

    private final TransactionTemplate template;

    public IsolatedRead(PlatformTransactionManager transactionManager) {
        if (transactionManager == null) {
            this.template = null;
        } else {
            this.template = new TransactionTemplate(transactionManager);
            this.template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            this.template.setReadOnly(true);
        }
    }

    /** For a unit test with no database: the work runs as it is. */
    public static IsolatedRead direct() {
        return new IsolatedRead(null);
    }

    public <T> T run(Supplier<T> work) {
        if (template == null) {
            return work.get();
        }
        return template.execute(status -> work.get());
    }
}
