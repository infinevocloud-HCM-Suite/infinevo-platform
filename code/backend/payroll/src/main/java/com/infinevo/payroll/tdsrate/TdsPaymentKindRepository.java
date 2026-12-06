package com.infinevo.payroll.tdsrate;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

/** Read-only access to the payment kinds (W-125.5). */
public interface TdsPaymentKindRepository extends JpaRepository<TdsPaymentKind, String> {

    List<TdsPaymentKind> findAllByOrderBySortOrderAsc();
}
