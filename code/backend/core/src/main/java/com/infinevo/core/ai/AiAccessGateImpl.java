package com.infinevo.core.ai;

import static net.logstash.logback.argument.StructuredArguments.kv;

import com.infinevo.core.subscription.Subscription;
import com.infinevo.core.subscription.SubscriptionRepository;
import com.infinevo.shared.impersonation.ActingAs;
import com.infinevo.shared.tenant.TenantContext;
import java.time.Clock;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Implementation of {@link AiAccessGate} (W-114.1).
 *
 * <p>The switch and the cap are read from {@code core.subscription}, the count from {@code core.ai_usage}, both
 * through row-level security for the tenant bound in {@link TenantContext}. The month is the calendar month in UTC,
 * taken from {@link Clock} so a test can move it; a new month is a new row and nothing resets.
 */
@Service
public class AiAccessGateImpl implements AiAccessGate {

    private static final Logger usage = LoggerFactory.getLogger(AiUsageRecorder.LOGGER);

    private final SubscriptionRepository subscriptionRepository;
    private final AiUsageRepository aiUsageRepository;
    private final Clock clock;

    @Autowired
    public AiAccessGateImpl(SubscriptionRepository subscriptionRepository, AiUsageRepository aiUsageRepository) {
        this(subscriptionRepository, aiUsageRepository, Clock.systemUTC());
    }

    AiAccessGateImpl(SubscriptionRepository subscriptionRepository, AiUsageRepository aiUsageRepository, Clock clock) {
        this.subscriptionRepository =
                Objects.requireNonNull(subscriptionRepository, "subscriptionRepository must not be null");
        this.aiUsageRepository = Objects.requireNonNull(aiUsageRepository, "aiUsageRepository must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    @Transactional(readOnly = true)
    public AiStatus status() {
        UUID tenantId = TenantContext.require();
        YearMonth month = currentMonth();
        if (ActingAs.isActing()) {
            // W-114.13b rule 2: off while acting as another user; nothing is read.
            return new AiStatus(false, null, 0, month.toString());
        }
        Optional<Subscription> subscription = subscriptionRepository.findByTenantId(tenantId);
        boolean enabled = subscription.map(Subscription::isAiEnabled).orElse(false);
        Integer cap = subscription.map(Subscription::getAiMonthlyRequestCap).orElse(null);
        int used = aiUsageRepository
                .findByTenantIdAndUsageMonth(tenantId, month.atDay(1))
                .map(AiUsage::getRequestCount)
                .orElse(0);
        return new AiStatus(enabled, cap, used, month.toString());
    }

    @Override
    @Transactional
    public int consume() {
        if (ActingAs.isActing()) {
            throw new AiDisabledException(AiActAsGuard.MESSAGE);
        }
        UUID tenantId = TenantContext.require();
        Subscription subscription =
                subscriptionRepository.findByTenantId(tenantId).orElseThrow(AiDisabledException::new);
        Integer cap = subscription.getAiMonthlyRequestCap();
        // The database refuses "on with no cap" (ck_subscription_ai_enabled_needs_cap); if it were ever seen, off.
        if (!subscription.isAiEnabled() || cap == null) {
            throw new AiDisabledException();
        }
        YearMonth month = currentMonth();
        int used = aiUsageRepository
                .countOne(tenantId, month.atDay(1), cap)
                .orElseThrow(() -> new AiCapReachedException(cap));
        if (used == eightyPercentMark(cap)) {
            // W-114.24: an equality, so it is written once a month per customer with no stored flag.
            AiUsageRecorder.withoutUserId(() -> usage.warn(
                    "ai_cap_80", kv("tenantId", tenantId), kv("used", used), kv("cap", cap), kv("month", month)));
        }
        return used;
    }

    /** The first whole number at or above 80% of the cap: 400 of 500, 3 of 3, 1 of 1 (W-114.24). */
    static int eightyPercentMark(int cap) {
        return (int) ((cap * 4L + 4) / 5);
    }

    private YearMonth currentMonth() {
        return YearMonth.from(clock.instant().atZone(ZoneOffset.UTC));
    }
}
