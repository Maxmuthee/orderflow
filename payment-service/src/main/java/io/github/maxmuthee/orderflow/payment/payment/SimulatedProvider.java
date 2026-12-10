package io.github.maxmuthee.orderflow.payment.payment;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Stands in for a real card or M-Pesa provider. The token picks the outcome, the way
 * payment providers' test modes work, so every path can be shown on demand.
 */
@Component
public class SimulatedProvider {

    private final long limitCents;

    public SimulatedProvider(@Value("${orderflow.payments.limit-cents}") long limitCents) {
        this.limitCents = limitCents;
    }

    public Outcome charge(String token, long amountCents) {
        if ("tok_declined".equals(token)) {
            return Outcome.failed("card_declined");
        }
        if ("tok_insufficient_funds".equals(token)) {
            return Outcome.failed("insufficient_funds");
        }
        if (amountCents > limitCents) {
            return Outcome.failed("amount_over_limit");
        }
        return new Outcome(true, null);
    }

    public record Outcome(boolean succeeded, String failureReason) {
        static Outcome failed(String reason) {
            return new Outcome(false, reason);
        }
    }
}
