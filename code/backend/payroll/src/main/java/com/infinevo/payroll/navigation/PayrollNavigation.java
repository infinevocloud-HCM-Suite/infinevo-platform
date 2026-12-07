package com.infinevo.payroll.navigation;

import com.infinevo.core.navigation.NavigationCatalogue.ItemDefinition;
import com.infinevo.core.navigation.NavigationContributor;
import com.infinevo.shared.entitlement.PlatformModule;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Payroll's menu items (W-47.2 §5). Each is here because its endpoint is in this module: the boot-time
 * catalogue check refuses an item whose {@code targetEndpoint} has no {@code GET} mapping.
 */
@Component
public class PayrollNavigation implements NavigationContributor {

    /** The payroll dashboard — {@code PayrollDashboardController}'s {@code GET /api/v1/payroll/dashboard} (W-47.5 §4). Listed first. */
    public static final ItemDefinition DASHBOARD = new ItemDefinition(
            "payroll.dashboard",
            "nav.payroll.dashboard",
            "/payroll/dashboard",
            "/api/v1/payroll/dashboard",
            PlatformModule.PAYROLL,
            "payroll.run.read");

    /** The pay run list — {@code PayRunController}'s {@code GET /api/v1/payroll/payruns}. */
    public static final ItemDefinition RUNS = new ItemDefinition(
            "payroll.runs",
            "nav.payroll.runs",
            "/payroll/runs",
            "/api/v1/payroll/payruns",
            PlatformModule.PAYROLL,
            "payroll.run.read");

    /**
     * Final settlements (W-90.4) — {@code SettlementController}'s {@code GET /api/v1/payroll/settlements}: the
     * list of full and final settlements, for whoever may read them.
     */
    public static final ItemDefinition SETTLEMENTS = new ItemDefinition(
            "payroll.settlements",
            "nav.payroll.settlements",
            "/payroll/settlements",
            "/api/v1/payroll/settlements",
            PlatformModule.PAYROLL,
            "payroll.settlement.read");

    /**
     * Payees and bills (W-125.6 §4, W-125.7 §4; one item since 2026-12-07) - {@code PayeeController}'s
     * {@code GET /api/v1/payroll/payees}: consultants, contractors and directors paid outside the pay run, with their
     * bills and the TDS deductions as tabs of the same screen. {@code payroll.payee.read}, which HR holds too; the
     * bills' {@code GET /api/v1/payroll/payee-bills} asks for the same action, so every tab opens for whoever sees the
     * item. Creating and approving bills ask for {@code payroll.payee_bill.manage} and
     * {@code payroll.payee_bill.approve}, which HR does not hold.
     */
    public static final ItemDefinition PAYEES = new ItemDefinition(
            "payroll.payees",
            "nav.payroll.payees",
            "/payroll/payees",
            "/api/v1/payroll/payees",
            PlatformModule.PAYROLL,
            "payroll.payee.read");

    /** Prior payroll import & history — {@code PriorPayrollController}'s {@code GET /api/v1/payroll/prior-payroll-imports} (W-38.1 §4). */
    public static final ItemDefinition PRIOR_PAYROLL = new ItemDefinition(
            "payroll.prior_payroll",
            "nav.payroll.prior_payroll",
            "/payroll/prior-payroll",
            "/api/v1/payroll/prior-payroll-imports",
            PlatformModule.PAYROLL,
            "payroll.run.read");

    /** Reimbursement claims — {@code ReimbursementClaimController}'s {@code GET /api/v1/payroll/reimbursement-claims} (W-47.4 §4). */
    public static final ItemDefinition CLAIMS = new ItemDefinition(
            "payroll.claims",
            "nav.payroll.claims",
            "/payroll/claims",
            "/api/v1/payroll/reimbursement-claims",
            PlatformModule.PAYROLL,
            "payroll.reimbursement_claim.read");

    /** Ad-hoc deductions — {@code EmployeeDeductionController}'s {@code GET /api/v1/payroll/employee-deductions} (W-47.4 §4). */
    public static final ItemDefinition DEDUCTIONS = new ItemDefinition(
            "payroll.deductions",
            "nav.payroll.deductions",
            "/payroll/deductions",
            "/api/v1/payroll/employee-deductions",
            PlatformModule.PAYROLL,
            "payroll.employee_deduction.read");

    /**
     * Proof of investment (D-152, W-47.3c) — {@code ProofChaseController}'s {@code GET /api/v1/payroll/proof-of-investment}
     * (W-34.3 §4): the verification queue and the chase list, for whoever may read any employee's proof.
     */
    public static final ItemDefinition PROOFS = new ItemDefinition(
            "payroll.proofs",
            "nav.payroll.proofs",
            "/payroll/proof-of-investment",
            "/api/v1/payroll/proof-of-investment",
            PlatformModule.PAYROLL,
            "payroll.proof.read");

    /**
     * Failed tax recalculations (D-151) — {@code TaxRecalcFailureController}'s
     * {@code GET /api/v1/payroll/tax-recalc-failures}, behind the same action; the retry asks for
     * {@code payroll.tax_declaration.verify}.
     */
    public static final ItemDefinition TAX_RECALC_FAILURES = new ItemDefinition(
            "payroll.tax_recalc_failures",
            "nav.payroll.tax_recalc_failures",
            "/payroll/tax/recalc-failures",
            "/api/v1/payroll/tax-recalc-failures",
            PlatformModule.PAYROLL,
            "payroll.tax_declaration.read");

    /**
     * Quarterly TDS return (W-89) — {@code TdsChallanController}'s {@code GET /api/v1/payroll/compliance/challans}:
     * the quarter's challans, their allocation to employees' TDS, and the Form 138 file.
     */
    public static final ItemDefinition TDS_RETURN = new ItemDefinition(
            "payroll.tds_return",
            "nav.payroll.tds_return",
            "/payroll/tax/tds-return",
            "/api/v1/payroll/compliance/challans",
            PlatformModule.PAYROLL,
            "payroll.tax.view");

    /**
     * Form 131 TDS statements per payee (W-125.11 §5) - {@code Form131Controller}'s
     * {@code GET /api/v1/payroll/compliance/131}: the current quarter's payees with TDS, behind Form 16's
     * {@code payroll.statutory_report.read}. The screen then reads {@code /131/{fy}/{quarter}} for the quarter chosen.
     */
    public static final ItemDefinition FORM_131 = new ItemDefinition(
            "payroll.form_131",
            "nav.payroll.form_131",
            "/payroll/tax/form-131",
            "/api/v1/payroll/compliance/131",
            PlatformModule.PAYROLL,
            "payroll.statutory_report.read");

    /**
     * Payroll settings (D-64) - the shell mounts {@code /payroll/settings/*} only under a path the feed names. Shown
     * to whoever manages payroll settings and, since the consultant TDS rates moved inside its TDS tab (founder
     * 2026-12-07), to whoever manages those rates ({@code payroll.tds_rate.manage}, which HR holds without
     * {@code payroll.settings.manage}). The target is {@code TdsPayeeRateController}'s
     * {@code GET /api/v1/payroll/settings/tds-rates}, the one settings read that already admits both actions, so a
     * visible item never answers 403 and no other settings endpoint is opened to HR. HR sees the TDS tab's
     * consultant rates only; every other tab still asks for {@code payroll.settings.manage}.
     */
    public static final ItemDefinition SETTINGS = new ItemDefinition(
                    "payroll.settings",
                    "nav.payroll.settings",
                    "/payroll/settings",
                    "/api/v1/payroll/settings/tds-rates",
                    PlatformModule.PAYROLL,
                    "payroll.settings.manage")
            .withAnyOf("payroll.tds_rate.manage");

    /** Salary components (D-64) — {@code EarningController}'s {@code GET /api/v1/payroll/components/earnings}. */
    public static final ItemDefinition COMPONENTS = new ItemDefinition(
            "payroll.components",
            "nav.payroll.components",
            "/payroll/components",
            "/api/v1/payroll/components/earnings",
            PlatformModule.PAYROLL,
            "payroll.structure.read");

    /** The module's screens, in menu order. */
    public static final List<ItemDefinition> LEAVES = List.of(
            DASHBOARD,
            RUNS,
            SETTLEMENTS,
            PAYEES,
            PRIOR_PAYROLL,
            CLAIMS,
            DEDUCTIONS,
            PROOFS,
            TAX_RECALC_FAILURES,
            TDS_RETURN,
            FORM_131,
            SETTINGS,
            COMPONENTS);

    /**
     * The one Payroll menu group (D-34). No action of its own: the feed hides it when every screen inside
     * is hidden, and gives it the first visible screen's path.
     */
    public static final ItemDefinition GROUP = new ItemDefinition(
            "payroll",
            "nav.payroll",
            DASHBOARD.path(),
            DASHBOARD.targetEndpoint(),
            PlatformModule.PAYROLL,
            null,
            LEAVES);

    @Override
    public List<ItemDefinition> items() {
        return List.of(GROUP);
    }
}
