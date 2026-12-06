package com.infinevo.payroll.tdsrate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

/**
 * Read-only mapping of {@code reference.tds_payment_kind} (W-125.5, {@code reference/V305__tds_payment_kinds.sql:15-27}):
 * a payment kind paid outside salary, with its s.393(1) Table serial number and sub-item. National law: no tenant.
 */
@Entity
@Table(name = "tds_payment_kind", schema = "reference")
@Immutable
public class TdsPaymentKind {

    @Id
    @Column(name = "code", length = 32, nullable = false)
    private String code;

    @Column(name = "name", length = 128, nullable = false)
    private String name;

    @Column(name = "act_section", length = 16, nullable = false)
    private String actSection;

    @Column(name = "table_sl_no", length = 16, nullable = false)
    private String tableSlNo;

    @Column(name = "sub_item", length = 16)
    private String subItem;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    protected TdsPaymentKind() {}

    /** For tests: the reference rows are seeded by the migration, never written by the application. */
    TdsPaymentKind(String code, String name, String actSection, String tableSlNo, String subItem, int sortOrder) {
        this.code = code;
        this.name = name;
        this.actSection = actSection;
        this.tableSlNo = tableSlNo;
        this.subItem = subItem;
        this.sortOrder = sortOrder;
    }

    public String getCode() {
        return code;
    }

    public String getName() {
        return name;
    }

    public String getActSection() {
        return actSection;
    }

    public String getTableSlNo() {
        return tableSlNo;
    }

    public String getSubItem() {
        return subItem;
    }

    public int getSortOrder() {
        return sortOrder;
    }
}
