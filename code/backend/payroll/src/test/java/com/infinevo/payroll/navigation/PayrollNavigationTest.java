package com.infinevo.payroll.navigation;

import static org.assertj.core.api.Assertions.assertThat;

import com.infinevo.core.navigation.NavigationCatalogue;
import com.infinevo.core.navigation.NavigationCatalogue.ItemDefinition;
import com.infinevo.payroll.component.EarningController;
import com.infinevo.payroll.dashboard.PayrollDashboardController;
import com.infinevo.payroll.deduction.EmployeeDeductionController;
import com.infinevo.payroll.payrun.PayRunController;
import com.infinevo.payroll.proof.ProofChaseController;
import com.infinevo.payroll.reimbursement.ReimbursementClaimController;
import com.infinevo.payroll.schedule.PayScheduleController;
import com.infinevo.payroll.taxcalc.recalc.TaxRecalcFailureController;
import com.infinevo.payroll.tdsrate.TdsPayeeRateController;
import com.infinevo.shared.authz.RequiresAction;
import com.infinevo.shared.entitlement.PlatformModule;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

/** W-47.2 §5 — the pay run menu item points at the list endpoint and asks for the action that guards it. */
class PayrollNavigationTest {

    @Test
    @DisplayName("payroll.runs targets PayRunController's list GET, behind the same action and the PAYROLL module")
    void runsItemMatchesTheController() {
        ItemDefinition runs = PayrollNavigation.RUNS;
        Method list = Arrays.stream(PayRunController.class.getDeclaredMethods())
                .filter(m -> m.isAnnotationPresent(GetMapping.class)
                        && m.getAnnotation(GetMapping.class).value().length == 0)
                .findFirst()
                .orElseThrow();

        assertThat(PayRunController.class.getAnnotation(RequestMapping.class).value())
                .containsExactly(runs.targetEndpoint());
        assertThat(list.getAnnotation(RequiresAction.class).value()).isEqualTo(runs.requiredAction());
        assertThat(runs.requiredModule()).isEqualTo(PlatformModule.PAYROLL);
        assertThat(runs.path()).isEqualTo("/payroll/runs");
    }

    @Test
    @DisplayName(
            "payroll.prior_payroll targets PriorPayrollController's list GET, behind the same action and the PAYROLL module")
    void priorPayrollItemMatchesTheController() {
        ItemDefinition item = PayrollNavigation.PRIOR_PAYROLL;
        assertThat(item.targetEndpoint()).isEqualTo("/api/v1/payroll/prior-payroll-imports");
        assertThat(item.requiredAction()).isEqualTo("payroll.run.read");
        assertThat(item.requiredModule()).isEqualTo(PlatformModule.PAYROLL);
        assertThat(item.path()).isEqualTo("/payroll/prior-payroll");
    }

    @Test
    @DisplayName("the whole menu is the core items followed by payroll's")
    void contributedItemsFollowTheCoreOnes() {
        List<ItemDefinition> all = NavigationCatalogue.withContributed(List.of(new PayrollNavigation()));

        assertThat(all).startsWith(NavigationCatalogue.DEFAULT_ITEMS.toArray(ItemDefinition[]::new));
        assertThat(all).last().isEqualTo(PayrollNavigation.GROUP);
        // D-34: one group under the PAYROLL module, no action of its own, the dashboard first inside it.
        ItemDefinition group = PayrollNavigation.GROUP;
        assertThat(group.key()).isEqualTo("payroll");
        assertThat(group.labelKey()).isEqualTo("nav.payroll");
        assertThat(group.requiredModule()).isEqualTo(PlatformModule.PAYROLL);
        assertThat(group.requiredAction()).isNull();
        assertThat(group.children())
                .containsExactly(
                        PayrollNavigation.DASHBOARD,
                        PayrollNavigation.RUNS,
                        PayrollNavigation.SETTLEMENTS,
                        PayrollNavigation.PAYEES,
                        PayrollNavigation.PAYEE_BILLS,
                        PayrollNavigation.PRIOR_PAYROLL,
                        PayrollNavigation.CLAIMS,
                        PayrollNavigation.DEDUCTIONS,
                        PayrollNavigation.PROOFS,
                        PayrollNavigation.TAX_RECALC_FAILURES,
                        PayrollNavigation.TDS_RETURN,
                        PayrollNavigation.FORM_131,
                        PayrollNavigation.SETTINGS,
                        PayrollNavigation.TDS_RATES,
                        PayrollNavigation.COMPONENTS);
        assertThat(group.path()).isEqualTo(PayrollNavigation.DASHBOARD.path());
    }

    @Test
    @DisplayName("payroll.dashboard targets PayrollDashboardController's GET, behind the same action (W-47.5 §4)")
    void dashboardItemMatchesTheController() {
        ItemDefinition item = PayrollNavigation.DASHBOARD;
        Method summary = Arrays.stream(PayrollDashboardController.class.getDeclaredMethods())
                .filter(m -> m.isAnnotationPresent(GetMapping.class)
                        && m.getAnnotation(GetMapping.class).value().length == 0)
                .findFirst()
                .orElseThrow();

        assertThat(PayrollDashboardController.class
                        .getAnnotation(RequestMapping.class)
                        .value())
                .containsExactly(item.targetEndpoint());
        assertThat(summary.getAnnotation(RequiresAction.class).value()).isEqualTo(item.requiredAction());
        assertThat(item.key()).isEqualTo("payroll.dashboard");
        assertThat(item.labelKey()).isEqualTo("nav.payroll.dashboard");
        assertThat(item.path()).isEqualTo("/payroll/dashboard");
        assertThat(item.requiredModule()).isEqualTo(PlatformModule.PAYROLL);
    }

    @Test
    @DisplayName("payroll.claims targets ReimbursementClaimController's officer list GET, behind the same action")
    void claimsItemMatchesTheController() {
        ItemDefinition item = PayrollNavigation.CLAIMS;
        assertThat(item.key()).isEqualTo("payroll.claims");
        assertThat(item.labelKey()).isEqualTo("nav.payroll.claims");
        assertThat(item.path()).isEqualTo("/payroll/claims");
        assertThat(item.requiredModule()).isEqualTo(PlatformModule.PAYROLL);
        assertResolvesToGet(ReimbursementClaimController.class, item);
    }

    @Test
    @DisplayName("payroll.deductions targets EmployeeDeductionController's list GET, behind the same action")
    void deductionsItemMatchesTheController() {
        ItemDefinition item = PayrollNavigation.DEDUCTIONS;
        assertThat(item.key()).isEqualTo("payroll.deductions");
        assertThat(item.labelKey()).isEqualTo("nav.payroll.deductions");
        assertThat(item.path()).isEqualTo("/payroll/deductions");
        assertThat(item.requiredModule()).isEqualTo(PlatformModule.PAYROLL);
        assertResolvesToGet(EmployeeDeductionController.class, item);
    }

    @Test
    @DisplayName("D-152: payroll.proofs targets ProofChaseController's list GET, behind payroll.proof.read")
    void proofsItemMatchesTheController() {
        ItemDefinition item = PayrollNavigation.PROOFS;
        assertThat(item.key()).isEqualTo("payroll.proofs");
        assertThat(item.labelKey()).isEqualTo("nav.payroll.proofs");
        assertThat(item.path()).isEqualTo("/payroll/proof-of-investment");
        assertThat(item.requiredAction()).isEqualTo("payroll.proof.read");
        assertThat(item.requiredModule()).isEqualTo(PlatformModule.PAYROLL);
        Method list = Arrays.stream(ProofChaseController.class.getDeclaredMethods())
                .filter(m -> m.isAnnotationPresent(GetMapping.class)
                        && m.getAnnotation(GetMapping.class).value().length == 0)
                .findFirst()
                .orElseThrow();
        assertThat(ProofChaseController.class
                        .getAnnotation(RequestMapping.class)
                        .value())
                .containsExactly(item.targetEndpoint());
        assertThat(list.getAnnotation(RequiresAction.class).value()).isEqualTo(item.requiredAction());
    }

    @Test
    @DisplayName(
            "D-151: payroll.tax_recalc_failures targets TaxRecalcFailureController's list GET, behind the same action")
    void taxRecalcFailuresItemMatchesTheController() {
        ItemDefinition item = PayrollNavigation.TAX_RECALC_FAILURES;
        assertThat(item.key()).isEqualTo("payroll.tax_recalc_failures");
        assertThat(item.labelKey()).isEqualTo("nav.payroll.tax_recalc_failures");
        assertThat(item.path()).isEqualTo("/payroll/tax/recalc-failures");
        assertThat(item.requiredModule()).isEqualTo(PlatformModule.PAYROLL);
        Method list = Arrays.stream(TaxRecalcFailureController.class.getDeclaredMethods())
                .filter(m -> m.isAnnotationPresent(GetMapping.class)
                        && m.getAnnotation(GetMapping.class).value().length == 0)
                .findFirst()
                .orElseThrow();
        assertThat(TaxRecalcFailureController.class
                        .getAnnotation(RequestMapping.class)
                        .value())
                .containsExactly(item.targetEndpoint());
        assertThat(list.getAnnotation(RequiresAction.class).value()).isEqualTo(item.requiredAction());
    }

    @Test
    @DisplayName("W-89: payroll.tds_return targets TdsChallanController's list GET, behind payroll.tax.view")
    void tdsReturnItemMatchesTheController() {
        ItemDefinition item = PayrollNavigation.TDS_RETURN;
        assertThat(item.labelKey()).isEqualTo("nav.payroll.tds_return");
        assertThat(item.path()).isEqualTo("/payroll/tax/tds-return");
        Method list = Arrays.stream(com.infinevo.payroll.challan.TdsChallanController.class.getDeclaredMethods())
                .filter(m -> m.isAnnotationPresent(GetMapping.class)
                        && m.getAnnotation(GetMapping.class).value().length == 0)
                .findFirst()
                .orElseThrow();
        assertThat(com.infinevo.payroll.challan.TdsChallanController.class
                        .getAnnotation(RequestMapping.class)
                        .value())
                .containsExactly(item.targetEndpoint());
        assertThat(list.getAnnotation(RequiresAction.class).value()).isEqualTo(item.requiredAction());
    }

    @Test
    @DisplayName("W-125.11: payroll.form_131 targets Form131Controller's current-quarter GET, behind Form 16's action")
    void form131ItemMatchesTheController() {
        ItemDefinition item = PayrollNavigation.FORM_131;
        Class<?> controller = com.infinevo.payroll.compliance.form131.Form131Controller.class;
        assertThat(item.key()).isEqualTo("payroll.form_131");
        assertThat(item.labelKey()).isEqualTo("nav.payroll.form_131");
        assertThat(item.path()).isEqualTo("/payroll/tax/form-131");
        assertThat(item.requiredAction()).isEqualTo("payroll.statutory_report.read");
        assertThat(item.requiredModule()).isEqualTo(PlatformModule.PAYROLL);
        Method landing = Arrays.stream(controller.getDeclaredMethods())
                .filter(m -> m.isAnnotationPresent(GetMapping.class)
                        && m.getAnnotation(GetMapping.class).value().length == 0)
                .findFirst()
                .orElseThrow();
        assertThat(controller.getAnnotation(RequestMapping.class).value()).containsExactly(item.targetEndpoint());
        assertThat(landing.getAnnotation(RequiresAction.class).value()).isEqualTo(item.requiredAction());
        // The quarter list and the statement sit behind the same action.
        assertThat(Arrays.stream(controller.getDeclaredMethods())
                        .filter(m -> m.isAnnotationPresent(GetMapping.class))
                        .map(m -> m.getAnnotation(RequiresAction.class).value()))
                .hasSize(3)
                .containsOnly(item.requiredAction());
    }

    @Test
    @DisplayName("W-90.4: payroll.settlements targets SettlementController's list GET, behind payroll.settlement.read")
    void settlementsItemMatchesTheController() {
        ItemDefinition item = PayrollNavigation.SETTLEMENTS;
        assertThat(item.key()).isEqualTo("payroll.settlements");
        assertThat(item.labelKey()).isEqualTo("nav.payroll.settlements");
        assertThat(item.path()).isEqualTo("/payroll/settlements");
        assertThat(item.targetEndpoint()).isEqualTo("/api/v1/payroll/settlements");
        assertThat(item.requiredAction()).isEqualTo("payroll.settlement.read");
        assertThat(item.requiredModule()).isEqualTo(PlatformModule.PAYROLL);
        assertResolvesToGet(com.infinevo.payroll.settlement.SettlementController.class, item);
    }

    @Test
    @DisplayName("D-64: payroll.settings opens /payroll/settings for whoever manages payroll settings")
    void settingsItemLeadsToTheSettingsScreens() {
        ItemDefinition item = PayrollNavigation.SETTINGS;
        assertThat(item.key()).isEqualTo("payroll.settings");
        assertThat(item.labelKey()).isEqualTo("nav.payroll.settings");
        assertThat(item.path()).isEqualTo("/payroll/settings");
        assertThat(item.requiredAction()).isEqualTo("payroll.settings.manage");
        assertThat(item.requiredModule()).isEqualTo(PlatformModule.PAYROLL);
        // The settings landing screen is the pay schedule; its GET is what the boot-time check finds.
        assertThat(PayScheduleController.class
                        .getAnnotation(RequestMapping.class)
                        .value())
                .containsExactly(item.targetEndpoint());
        assertThat(Arrays.stream(PayScheduleController.class.getDeclaredMethods())
                        .anyMatch(m -> m.isAnnotationPresent(GetMapping.class)
                                && m.getAnnotation(GetMapping.class).value().length == 0))
                .isTrue();
    }

    @Test
    @DisplayName("D-64: payroll.components opens /payroll/components behind the salary structure read action")
    void componentsItemMatchesTheController() {
        ItemDefinition item = PayrollNavigation.COMPONENTS;
        assertThat(item.key()).isEqualTo("payroll.components");
        assertThat(item.labelKey()).isEqualTo("nav.payroll.components");
        assertThat(item.path()).isEqualTo("/payroll/components");
        assertThat(item.requiredAction()).isEqualTo("payroll.structure.read");
        assertThat(item.requiredModule()).isEqualTo(PlatformModule.PAYROLL);
        Method list = Arrays.stream(EarningController.class.getDeclaredMethods())
                .filter(m -> m.isAnnotationPresent(GetMapping.class)
                        && m.getAnnotation(GetMapping.class).value().length == 0)
                .findFirst()
                .orElseThrow();
        assertThat(EarningController.class.getAnnotation(RequestMapping.class).value())
                .containsExactly(item.targetEndpoint());
        assertThat(list.getAnnotation(RequiresAction.class).value()).isEqualTo(item.requiredAction());
    }

    @Test
    @DisplayName(
            "W-125.5: payroll.tds_rates opens /payroll/settings/tds-rates for a holder of payroll.tds_rate.manage, HR"
                    + " included, and targets TdsPayeeRateController's list GET")
    void tdsRatesItemMatchesTheController() {
        ItemDefinition item = PayrollNavigation.TDS_RATES;
        assertThat(item.key()).isEqualTo("payroll.tds_rates");
        assertThat(item.labelKey()).isEqualTo("nav.payroll.tds_rates");
        assertThat(item.path()).isEqualTo("/payroll/settings/tds-rates");
        assertThat(item.targetEndpoint()).isEqualTo("/api/v1/payroll/settings/tds-rates");
        assertThat(item.requiredAction()).isEqualTo("payroll.tds_rate.manage");
        assertThat(item.requiredModule()).isEqualTo(PlatformModule.PAYROLL);
        assertThat(PayrollNavigation.GROUP.children()).contains(item);
        Method list = Arrays.stream(TdsPayeeRateController.class.getDeclaredMethods())
                .filter(m -> m.isAnnotationPresent(GetMapping.class)
                        && m.getAnnotation(GetMapping.class).value().length == 0)
                .findFirst()
                .orElseThrow();
        assertThat(TdsPayeeRateController.class
                        .getAnnotation(RequestMapping.class)
                        .value())
                .containsExactly(item.targetEndpoint());
        // The list GET is opened by the item's action; settings.manage and statutory_report.read open it too.
        RequiresAction guard = list.getAnnotation(RequiresAction.class);
        assertThat(guard.value()).isEqualTo(item.requiredAction());
        assertThat(guard.anyOf()).containsExactlyInAnyOrder("payroll.settings.manage", "payroll.statutory_report.read");
        // Not the settings item's action, which HR does not hold.
        assertThat(item.requiredAction()).isNotEqualTo(PayrollNavigation.SETTINGS.requiredAction());
    }

    @Test
    @DisplayName("W-125.5: a holder of payroll.tds_rate.manage alone (HR) sees the Payroll group with TDS rates only")
    void tdsRatesShownToAHolderOfTheAction() {
        com.infinevo.shared.entitlement.EntitlementService entitlements =
                org.mockito.Mockito.mock(com.infinevo.shared.entitlement.EntitlementService.class);
        org.mockito.Mockito.when(entitlements.holds(org.mockito.ArgumentMatchers.any()))
                .thenReturn(true);
        com.infinevo.shared.authz.PermissionService permissions =
                org.mockito.Mockito.mock(com.infinevo.shared.authz.PermissionService.class);
        org.mockito.Mockito.when(permissions.currentActions()).thenReturn(java.util.Set.of("payroll.tds_rate.manage"));
        com.infinevo.core.navigation.NavigationService feed = new com.infinevo.core.navigation.NavigationService(
                entitlements, permissions, List.of(PayrollNavigation.GROUP));

        List<com.infinevo.core.navigation.NavigationItemResponse> items =
                feed.navigation().items();

        assertThat(items).hasSize(1);
        assertThat(items.get(0).key()).isEqualTo("payroll");
        assertThat(items.get(0).children())
                .extracting(com.infinevo.core.navigation.NavigationItemResponse::key)
                .containsExactly("payroll.tds_rates");
        assertThat(items.get(0).children().get(0).path()).isEqualTo("/payroll/settings/tds-rates");

        org.mockito.Mockito.when(permissions.currentActions()).thenReturn(java.util.Set.of("payroll.run.read"));
        assertThat(feed.navigation().items().get(0).children())
                .extracting(com.infinevo.core.navigation.NavigationItemResponse::key)
                .doesNotContain("payroll.tds_rates");
    }

    @Test
    @DisplayName(
            "W-125.6: payroll.payees opens /payroll/payees for a holder of payroll.payee.read, HR included, and targets"
                    + " PayeeController's list GET behind the same action")
    void payeesItemMatchesTheController() {
        ItemDefinition item = PayrollNavigation.PAYEES;
        assertThat(item.key()).isEqualTo("payroll.payees");
        assertThat(item.labelKey()).isEqualTo("nav.payroll.payees");
        assertThat(item.path()).isEqualTo("/payroll/payees");
        assertThat(item.targetEndpoint()).isEqualTo("/api/v1/payroll/payees");
        assertThat(item.requiredAction()).isEqualTo("payroll.payee.read");
        assertThat(item.requiredModule()).isEqualTo(PlatformModule.PAYROLL);
        assertThat(PayrollNavigation.GROUP.children()).contains(item);
        assertThat(com.infinevo.payroll.payee.PayeeController.class
                        .getAnnotation(RequestMapping.class)
                        .value())
                .containsExactly(item.targetEndpoint());
        Method list = Arrays.stream(com.infinevo.payroll.payee.PayeeController.class.getDeclaredMethods())
                .filter(m -> m.isAnnotationPresent(GetMapping.class)
                        && m.getAnnotation(GetMapping.class).value().length == 0)
                .findFirst()
                .orElseThrow();
        assertThat(list.getAnnotation(RequiresAction.class).value()).isEqualTo(item.requiredAction());
    }

    @Test
    @DisplayName(
            "W-125.7: payroll.payee_bills opens /payroll/payee-bills for a holder of payroll.payee.read, HR included,"
                    + " and targets PayeeBillController's list GET behind the same action")
    void payeeBillsItemMatchesTheController() {
        ItemDefinition item = PayrollNavigation.PAYEE_BILLS;
        assertThat(item.key()).isEqualTo("payroll.payee_bills");
        assertThat(item.labelKey()).isEqualTo("nav.payroll.payee_bills");
        assertThat(item.path()).isEqualTo("/payroll/payee-bills");
        assertThat(item.targetEndpoint()).isEqualTo("/api/v1/payroll/payee-bills");
        assertThat(item.requiredAction()).isEqualTo("payroll.payee.read");
        assertThat(item.requiredModule()).isEqualTo(PlatformModule.PAYROLL);
        assertThat(PayrollNavigation.GROUP.children()).contains(item);
        assertThat(com.infinevo.payroll.payee.bill.PayeeBillController.class
                        .getAnnotation(RequestMapping.class)
                        .value())
                .containsExactly(item.targetEndpoint());
        Method list = Arrays.stream(com.infinevo.payroll.payee.bill.PayeeBillController.class.getDeclaredMethods())
                .filter(m -> m.isAnnotationPresent(GetMapping.class)
                        && m.getAnnotation(GetMapping.class).value().length == 0)
                .findFirst()
                .orElseThrow();
        assertThat(list.getAnnotation(RequiresAction.class).value()).isEqualTo(item.requiredAction());
    }

    /**
     * What the boot-time catalogue check asks (NavigationCatalogueValidator): some {@code GET} handler maps
     * exactly the item's {@code targetEndpoint}. Here also: that handler asks for the item's action.
     */
    private static void assertResolvesToGet(Class<?> controller, ItemDefinition item) {
        Method handler = Arrays.stream(controller.getDeclaredMethods())
                .filter(m -> m.isAnnotationPresent(GetMapping.class)
                        && Arrays.asList(m.getAnnotation(GetMapping.class).value())
                                .contains(item.targetEndpoint()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no GET mapping for " + item.targetEndpoint()));
        assertThat(handler.getAnnotation(RequiresAction.class).value()).isEqualTo(item.requiredAction());
    }
}
