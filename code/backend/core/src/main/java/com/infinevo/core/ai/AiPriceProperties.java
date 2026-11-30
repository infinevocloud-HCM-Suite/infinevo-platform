package com.infinevo.core.ai;

import java.math.BigDecimal;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The AI model's list prices, for the platform admin's estimated cost (W-114.24, spec "Estimated cost"). Settings,
 * because the price changes with the model. Prices are per one million tokens, in {@link #currency()}.
 */
@Component
public class AiPriceProperties {

    /** The defaults: the list prices the research review read for the current deployment. */
    public static final AiPriceProperties DEFAULTS =
            new AiPriceProperties(new BigDecimal("0.44"), new BigDecimal("1.76"), new BigDecimal("0.44"), "USD");

    private final BigDecimal inputPerMillion;
    private final BigDecimal outputPerMillion;
    private final BigDecimal cachedInputPerMillion;
    private final String currency;

    @Autowired
    public AiPriceProperties(
            @Value("${infinevo.ai.price.input-per-million:0.44}") BigDecimal inputPerMillion,
            @Value("${infinevo.ai.price.output-per-million:1.76}") BigDecimal outputPerMillion,
            @Value("${infinevo.ai.price.cached-input-per-million:0.44}") BigDecimal cachedInputPerMillion,
            @Value("${infinevo.ai.price.currency:USD}") String currency) {
        this.inputPerMillion = requirePrice(inputPerMillion, "input-per-million");
        this.outputPerMillion = requirePrice(outputPerMillion, "output-per-million");
        this.cachedInputPerMillion = requirePrice(cachedInputPerMillion, "cached-input-per-million");
        this.currency = currency == null || currency.isBlank() ? "USD" : currency.strip();
    }

    private static BigDecimal requirePrice(BigDecimal price, String name) {
        Objects.requireNonNull(price, "infinevo.ai.price." + name + " must be set");
        if (price.signum() < 0) {
            throw new IllegalStateException("infinevo.ai.price." + name + " must not be negative");
        }
        return price;
    }

    public BigDecimal inputPerMillion() {
        return inputPerMillion;
    }

    public BigDecimal outputPerMillion() {
        return outputPerMillion;
    }

    public BigDecimal cachedInputPerMillion() {
        return cachedInputPerMillion;
    }

    public String currency() {
        return currency;
    }
}
