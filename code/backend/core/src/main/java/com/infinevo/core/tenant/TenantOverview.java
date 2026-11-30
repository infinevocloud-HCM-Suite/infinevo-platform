package com.infinevo.core.tenant;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Overview of a tenant including subscription status, granted modules, and user count (W-65.1).
 *
 * <p>{@code admin_invitation} is the state of the tenant's administrator invitation (D-42).
 *
 * <p>W-84.1 (V188): {@code employee_count} counts employees not soft-deleted and not {@code TERMINATED};
 * {@code employee_limit} is {@code null} for unlimited; {@code plan} and {@code support_plan} are {@code null} until set.
 *
 * <p>W-114.1 (V192): {@code ai_enabled} is the AI helper switch ({@code false} with no subscription row);
 * {@code ai_monthly_request_cap} is {@code null} until set; {@code ai_usage_this_month} counts this calendar month's
 * requests (UTC), {@code 0} when none.
 *
 * <p>W-114.24 (V231): this month's input, output and cached input tokens, {@code 0} when none; and their estimated
 * cost as a two-decimal string in {@code ai_cost_currency}, worked out from the price settings when read. Platform
 * staff only: a customer's own {@code GET /api/v1/ai/status} carries neither.
 */
public record TenantOverview(
        @JsonProperty("tenant_id") UUID tenantId,
        @JsonProperty("name") String name,
        @JsonProperty("country_code") String countryCode,
        @JsonProperty("timezone") String timezone,
        @JsonProperty("status") String status,
        @JsonProperty("modules") List<String> modules,
        @JsonProperty("created_at") Instant createdAt,
        @JsonProperty("current_period_end") LocalDate currentPeriodEnd,
        @JsonProperty("user_count") long userCount,
        @JsonProperty("admin_invitation") AdminInvitation adminInvitation,
        @JsonProperty("employee_count") long employeeCount,
        @JsonProperty("employee_limit") Integer employeeLimit,
        @JsonProperty("plan") String plan,
        @JsonProperty("support_plan") String supportPlan,
        @JsonProperty("ai_enabled") boolean aiEnabled,
        @JsonProperty("ai_monthly_request_cap") Integer aiMonthlyRequestCap,
        @JsonProperty("ai_usage_this_month") int aiUsageThisMonth,
        @JsonProperty("ai_input_tokens_this_month") long aiInputTokensThisMonth,
        @JsonProperty("ai_output_tokens_this_month") long aiOutputTokensThisMonth,
        @JsonProperty("ai_cached_input_tokens_this_month") long aiCachedInputTokensThisMonth,
        @JsonProperty("ai_estimated_cost_this_month") String aiEstimatedCostThisMonth,
        @JsonProperty("ai_cost_currency") String aiCostCurrency) {

    /** As W-114.1 built it: no tokens and no cost yet. */
    public TenantOverview(
            UUID tenantId,
            String name,
            String countryCode,
            String timezone,
            String status,
            List<String> modules,
            Instant createdAt,
            LocalDate currentPeriodEnd,
            long userCount,
            AdminInvitation adminInvitation,
            long employeeCount,
            Integer employeeLimit,
            String plan,
            String supportPlan,
            boolean aiEnabled,
            Integer aiMonthlyRequestCap,
            int aiUsageThisMonth) {
        this(
                tenantId,
                name,
                countryCode,
                timezone,
                status,
                modules,
                createdAt,
                currentPeriodEnd,
                userCount,
                adminInvitation,
                employeeCount,
                employeeLimit,
                plan,
                supportPlan,
                aiEnabled,
                aiMonthlyRequestCap,
                aiUsageThisMonth,
                0,
                0,
                0,
                null,
                null);
    }

    /** The same overview with this month's estimated AI cost (W-114.24). */
    public TenantOverview withAiCost(String estimatedCost, String currency) {
        return new TenantOverview(
                tenantId,
                name,
                countryCode,
                timezone,
                status,
                modules,
                createdAt,
                currentPeriodEnd,
                userCount,
                adminInvitation,
                employeeCount,
                employeeLimit,
                plan,
                supportPlan,
                aiEnabled,
                aiMonthlyRequestCap,
                aiUsageThisMonth,
                aiInputTokensThisMonth,
                aiOutputTokensThisMonth,
                aiCachedInputTokensThisMonth,
                estimatedCost,
                currency);
    }

    /** Where the tenant's administrator invitation stands, as {@code core.list_tenants()} (V159) reports it. */
    public enum AdminInvitationStatus {
        /** A live invitation carrying {@code tenant-admin} is open. */
        PENDING,
        /** An invitation carrying {@code tenant-admin} was accepted. */
        ACCEPTED,
        /** Neither. */
        NONE;

        /** Unknown or missing values read as {@link #NONE}. */
        public static AdminInvitationStatus of(String value) {
            if (value == null) {
                return NONE;
            }
            try {
                return valueOf(value.trim());
            } catch (IllegalArgumentException e) {
                return NONE;
            }
        }
    }

    /** The administrator invitation: its email ({@code null} for {@code NONE}) and status. */
    public record AdminInvitation(
            @JsonProperty("email") String email, @JsonProperty("status") AdminInvitationStatus status) {

        public static final AdminInvitation NONE = new AdminInvitation(null, AdminInvitationStatus.NONE);
    }
}
