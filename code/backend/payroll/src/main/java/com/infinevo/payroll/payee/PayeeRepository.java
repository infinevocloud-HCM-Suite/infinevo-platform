package com.infinevo.payroll.payee;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** {@code payroll.payee} (W-125.6). Every finder names the tenant; RLS is the backstop. */
public interface PayeeRepository extends JpaRepository<Payee, UUID> {

    Optional<Payee> findByIdAndTenantId(UUID id, UUID tenantId);

    List<Payee> findByTenantId(UUID tenantId);

    /** The open payee of an employee, at most one ({@code uk_payee_tenant_employee_open}). */
    Optional<Payee> findFirstByTenantIdAndEmployeeIdAndStatus(UUID tenantId, UUID employeeId, PayeeStatus status);
}
